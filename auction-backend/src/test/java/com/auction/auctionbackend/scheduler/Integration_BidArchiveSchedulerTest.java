package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.domain.bid.BidRecordId;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Integration coverage for {@link BidArchiveScheduler} (plan Task 5.3,
 * design §12.2, decision 9).
 *
 * <p>Boots the full Spring context against docker-compose MySQL/Redis,
 * seeds two {@code bid_record} rows via {@link JdbcTemplate} (one with a
 * backdated {@code created_at}, one fresh), drives
 * {@link BidArchiveScheduler#archiveBatch(Instant)} directly, and asserts:
 * <ul>
 *   <li>the old row is gone from {@code bid_record} AND present in
 *       {@code bid_record_archive},</li>
 *   <li>the recent row is untouched on both sides,</li>
 *   <li>the moved row count matches,</li>
 *   <li>all column values of the archived row are preserved verbatim.</li>
 * </ul>
 *
 * <p>Why we insert with {@code JdbcTemplate} rather than
 * {@code bidRepository.save(...)}: {@link BidRecord#createdAt} is
 * annotated {@code insertable=false, updatable=false} (the column is a
 * DB {@code CURRENT_TIMESTAMP(3)} default), and the entity has a
 * composite primary key {@code (id, created_at)} with {@code id} as
 * IDENTITY. Hibernate refuses IDENTITY on a composite id, so the
 * only way to seed a row with an explicit {@code created_at} is to
 * bypass the ORM — exactly what {@code BidService} does in production.
 */
class Integration_BidArchiveSchedulerTest extends AbstractIntegrationTest {

    @Autowired BidArchiveScheduler scheduler;
    @Autowired BidRepository bidRepository;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTables() {
        // Both sides of the archive pipeline must be cleared — the test
        // asserts the row appears in the archive AND disappears from the
        // hot table, so a prior run's residue would create false positives.
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        jdbcTemplate.execute("TRUNCATE TABLE bid_record");
        jdbcTemplate.execute("TRUNCATE TABLE bid_record_archive");
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    @Test
    void archives_rows_older_than_6_months_and_leaves_recent_rows() {
        // Arrange: one row 200 days old (way past the 180-day cutoff) and
        // one row 1 hour old. The test cuts off at now()-180d so the old
        // row qualifies and the recent one does not.
        Instant oldCreatedAt = Instant.now().minus(200, ChronoUnit.DAYS);
        Instant recentCreatedAt = Instant.now().minus(1, ChronoUnit.HOURS);
        String oldDebounceKey = "old-" + UUID.randomUUID();
        String recentDebounceKey = "recent-" + UUID.randomUUID();
        long oldBidId = insertBid(1L, 10001L, "100.00", oldDebounceKey, oldCreatedAt);
        long recentBidId = insertBid(1L, 10002L, "200.00", recentDebounceKey, recentCreatedAt);
        // Read back the stored timestamps — bid_record.created_at is
        // DATETIME(3) (millisecond precision), but Instant.now() returns
        // nanosecond precision, so a findById with the original Instant
        // would miss the row by sub-millisecond drift. We round to
        // milliseconds to match what MySQL stored.
        Instant oldStoredAt = readCreatedAt(oldBidId);
        Instant recentStoredAt = readCreatedAt(recentBidId);

        // Act: drive the batch directly with a 180-day cutoff. We do NOT
        // wait on the monthly cron — the entry point is package-public
        // for deterministic testing.
        Instant cutoff = Instant.now().minus(180, ChronoUnit.DAYS);
        int moved = scheduler.archiveBatch(cutoff);

        // Assert: exactly one row moved.
        assertThat(moved).isEqualTo(1);

        // Assert: old row is gone from the hot table.
        assertThat(bidRepository.findById(new BidRecordId(oldBidId, oldStoredAt)))
            .as("old row should be removed from bid_record after archival")
            .isEmpty();

        // Assert: recent row is still on the hot table.
        assertThat(bidRepository.findById(new BidRecordId(recentBidId, recentStoredAt)))
            .as("recent row must not be archived")
            .isPresent();

        // Assert: exactly one row landed in the archive (and it's our
        // old row, not the recent one).
        List<Long> archivedIds = jdbcTemplate.queryForList(
            "SELECT id FROM bid_record_archive", Long.class);
        assertThat(archivedIds)
            .as("old row should appear in bid_record_archive")
            .containsExactly(oldBidId);

        // Assert: the archive row's column values are preserved verbatim
        // (auction_id, user_id, price, debounce_key, created_at).
        ArchiveRow archived = jdbcTemplate.queryForObject(
            "SELECT id, auction_id, user_id, price, debounce_key, created_at " +
            "FROM bid_record_archive WHERE id = ?",
            (rs, rn) -> new ArchiveRow(
                rs.getLong("id"),
                rs.getLong("auction_id"),
                rs.getLong("user_id"),
                rs.getBigDecimal("price"),
                rs.getString("debounce_key"),
                rs.getTimestamp("created_at").toInstant()),
            oldBidId);
        assertThat(archived.auctionId).isEqualTo(1L);
        assertThat(archived.userId).isEqualTo(10001L);
        assertThat(archived.price).isEqualByComparingTo("100.00");
        assertThat(archived.debounceKey).isEqualTo(oldDebounceKey);
        assertThat(archived.createdAt).isCloseTo(oldCreatedAt, within(1, ChronoUnit.SECONDS));
    }

    @Test
    void does_nothing_when_nothing_is_old_enough() {
        // Arrange: a single fresh row.
        Instant recentCreatedAt = Instant.now().minus(10, ChronoUnit.MINUTES);
        long bidId = insertBid(1L, 10003L, "50.00",
            "fresh-" + UUID.randomUUID(), recentCreatedAt);
        // Read back the stored timestamp (DATETIME(3) precision).
        Instant storedAt = readCreatedAt(bidId);

        // Act
        int moved = scheduler.archiveBatch(Instant.now().minus(180, ChronoUnit.DAYS));

        // Assert: nothing moved, hot row is intact, archive is empty.
        assertThat(moved).isZero();
        assertThat(bidRepository.findById(new BidRecordId(bidId, storedAt)))
            .isPresent();
        assertThat(jdbcTemplate.queryForList(
            "SELECT id FROM bid_record_archive", Long.class))
            .isEmpty();
    }

    @Test
    void does_nothing_when_hot_table_is_empty() {
        // Arrange: no rows.
        // Act
        int moved = scheduler.archiveBatch(Instant.now().minus(180, ChronoUnit.DAYS));

        // Assert
        assertThat(moved).isZero();
        assertThat(jdbcTemplate.queryForList(
            "SELECT id FROM bid_record_archive", Long.class))
            .isEmpty();
    }

    /**
     * INSERT a {@code bid_record} row with an explicit {@code created_at}.
     * Mirrors {@code BidService.insertBidRecord} but adds the timestamp
     * column to the parameter list (the production insert relies on the
     * DB DEFAULT, which is fine for live traffic but useless for
     * time-travel integration tests).
     */
    private long insertBid(Long auctionId, Long userId, String price,
                            String debounceKey, Instant createdAt) {
        // Use a separate INSERT — auto-generated id comes back via LAST_INSERT_ID().
        jdbcTemplate.update(
            "INSERT INTO bid_record (auction_id, user_id, price, debounce_key, created_at) " +
            "VALUES (?, ?, ?, ?, ?)",
            auctionId, userId, new BigDecimal(price), debounceKey,
            Timestamp.from(createdAt));
        Long id = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return id == null ? 0L : id;
    }

    /**
     * Read back the {@code created_at} that MySQL actually stored for a
     * bid id. {@code DATETIME(3)} only carries millisecond precision, so
     * the in-memory {@link Instant} we INSERTed (nanosecond precision)
     * may differ from what's on disk. This helper returns the value a
     * subsequent {@code findById} must use to match the row.
     */
    private Instant readCreatedAt(long bidId) {
        return jdbcTemplate.queryForObject(
            "SELECT created_at FROM bid_record WHERE id = ?",
            (rs, rn) -> rs.getTimestamp("created_at").toInstant(),
            bidId);
    }

    /** Local row holder so the archive-read assertion reads cleanly. */
    private record ArchiveRow(long id, long auctionId, long userId,
                              BigDecimal price, String debounceKey,
                              Instant createdAt) {}
}
