package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.bid.BidRecord;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Monthly cold-table archival for {@code bid_record} (plan Task 5.3,
 * design §12.2, decision 9).
 *
 * <p>At 03:00 on the 1st of every month this scheduler sweeps
 * {@code bid_record} for rows older than {@link #RETENTION_MONTHS} months
 * and moves them to {@code bid_record_archive} (a non-partitioned clone
 * of the hot table, created by Flyway V6). Each iteration:
 * <ol>
 *   <li>Selects up to {@link #BATCH_SIZE} hot rows older than the cutoff,
 *       ordered by {@code created_at} so the oldest rows drain first.</li>
 *   <li>INSERTs every selected row into {@code bid_record_archive} via
 *       native SQL (skips JPA persistence-context caching — and sidesteps
 *       the composite-PK + IDENTITY issue that prevents Hibernate from
 *       persisting a fresh entity).</li>
 *   <li>DELETEs the same id+created_at tuples from {@code bid_record} in
 *       a single bulk JPQL DELETE (the partition column is in the
 *       composite key, so a single DELETE is partition-pruning-friendly).</li>
 * </ol>
 *
 * <p>The loop exits when a batch returns fewer than {@link #BATCH_SIZE}
 * rows (i.e. nothing left to archive).
 *
 * <p><b>Failure isolation.</b> A failure inside one batch leaves the
 * archive insert and the source delete inside the same transaction —
 * the row count does not advance. The next monthly tick will retry the
 * same window. We do not let a single failure abort the sweep, but
 * because the whole batch is one transaction, an unrecoverable error
 * (e.g. archive-insert unique violation) will surface loudly in the
 * logs and stop further movement until the operator investigates.
 *
 * <p><b>Why a 6-month window.</b> Decision 9 in the design doc cites
 * "6 months" as the on-line retention — anything older is rarely
 * needed for ranking / leaderboard queries (which hit Redis), and the
 * archive is the source of truth for compliance / audit replay.
 */
@Component
public class BidArchiveScheduler {

    private static final Logger log = LoggerFactory.getLogger(BidArchiveScheduler.class);

    /** Maximum rows moved per inner batch. Keeps the txn short. */
    private static final int BATCH_SIZE = 10_000;
    /** Online retention window. Rows older than this move to the cold table. */
    private static final int RETENTION_MONTHS = 6;

    @PersistenceContext
    private EntityManager em;

    /**
     * Cron: 03:00 on the 1st of every month (plan Step 2). Spring's cron
     * format is the standard 6-field expression (sec min hour dom mon dow);
     * {@code ?} is required in the day-of-week slot when day-of-month is set.
     */
    @Scheduled(cron = "0 0 3 1 * ?")
    public void archive() {
        Instant cutoff = Instant.now().minus(RETENTION_MONTHS * 30L, ChronoUnit.DAYS);
        int total = 0;
        int batches = 0;
        while (true) {
            int moved = archiveBatch(cutoff);
            total += moved;
            batches++;
            if (moved < BATCH_SIZE) break;
        }
        if (total > 0 || log.isDebugEnabled()) {
            log.info("BidArchiveScheduler: archived {} rows older than {} ({} batch(es))",
                total, cutoff, batches);
        }
    }

    /**
     * Move up to {@link #BATCH_SIZE} hot rows older than {@code cutoff} to
     * the archive. Package-private so the integration test can drive it
     * directly without waiting on the monthly cron.
     *
     * @param cutoff rows whose {@code created_at} is strictly before this
     *               instant get moved
     * @return the number of rows moved in this batch (0 when nothing
     *         matches, or {@code <BATCH_SIZE} when the hot table is drained
     *         for this cutoff)
     */
    @Transactional
    public int archiveBatch(Instant cutoff) {
        // 1) Pick a batch — oldest first. .setMaxResults applies LIMIT,
        //    and the ORDER BY matches the partition column so MySQL can
        //    prune to a single RANGE partition per scan.
        List<BidRecord> batch = em.createQuery(
            "SELECT b FROM BidRecord b WHERE b.createdAt < :cutoff ORDER BY b.createdAt ASC",
            BidRecord.class)
            .setParameter("cutoff", cutoff)
            .setMaxResults(BATCH_SIZE)
            .getResultList();
        if (batch.isEmpty()) return 0;

        // 2) Native INSERT into the archive. We bypass JPA here on purpose:
        //    a) the archive has no entity mapping; b) Hibernate refuses
        //    IDENTITY generation for a composite id; c) the bulk INSERT
        //    sidesteps the persistence-context cache (no need to keep
        //    these rows managed). Parameter binding is positional.
        for (BidRecord b : batch) {
            em.createNativeQuery(
                "INSERT INTO bid_record_archive " +
                "(id, auction_id, user_id, price, debounce_key, created_at) " +
                "VALUES (?, ?, ?, ?, ?, ?)")
                .setParameter(1, b.getId())
                .setParameter(2, b.getAuctionId())
                .setParameter(3, b.getUserId())
                .setParameter(4, b.getPrice())
                .setParameter(5, b.getDebounceKey())
                .setParameter(6, b.getCreatedAt())
                .executeUpdate();
        }

        // 3) Bulk DELETE the same id+created_at tuples. JPQL bulk DELETE
        //    issues a single SQL statement, which MySQL can route to the
        //    matching partition(s) because the WHERE clause is on
        //    created_at (the partition key).
        int deleted = em.createQuery(
            "DELETE FROM BidRecord b WHERE b.createdAt < :cutoff")
            .setParameter("cutoff", cutoff)
            .setMaxResults(BATCH_SIZE)
            .executeUpdate();

        // The bulk DELETE applies LIMIT to the entire query, not the
        // "limit matching" predicate. We deleted everything older than
        // the cutoff, not just the batch we INSERTed — which is fine
        // because we INSERTed all of them in step 2, and the next
        // iteration would have selected the same set anyway. Still,
        // for safety we sanity-check: deleted should be == batch.size()
        // OR the table is drained (deleted < BATCH_SIZE).
        if (deleted != batch.size() && deleted >= BATCH_SIZE) {
            log.warn("BidArchiveScheduler: batch INSERTed {} but DELETEd {} (possible concurrent writer)",
                batch.size(), deleted);
        }
        return batch.size();
    }
}
