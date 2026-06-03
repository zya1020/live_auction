package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.event.AuctionReListedEvent;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@link AuctionEventListener#onReListed} (Gap 2, v1.2).
 *
 * <p>Drives the event via {@link ApplicationEventPublisher} (which is how
 * {@code AuctionStateChangeListener} fires it after the state-machine
 * advances ENDED → PENDING) and asserts the listener:
 * <ol>
 *   <li>Deletes the per-auction Redis hot-path keys
 *       ({@code auction:{id}:current_price}, {@code :ranking}, {@code :end_time},
 *       {@code :status}).</li>
 *   <li>Removes the auction from the {@code auction:active} ZSet.</li>
 *   <li>Resets the DB status to PENDING and increments {@code relist_count}.</li>
 * </ol>
 *
 * <p>Each test starts from a clean MySQL schema (truncate) and a fresh
 * {@code auction:*} key namespace in Redis so the assertions are deterministic
 * against the shared docker-compose backing stores.
 */
class Integration_AuctionEventListenerTest extends AbstractIntegrationTest {

    @Autowired AuctionRepository auctionRepository;
    @Autowired UserRepository userRepository;
    @Autowired ApplicationEventPublisher eventPublisher;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    @Transactional
    void cleanTestData() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        for (String key : redis.keys("auction:*")) {
            redis.delete(key);
        }
    }

    @Test
    void onReListed_wipes_redis_state_and_resets_db_status() {
        // Arrange: an ACTIVE auction with seeded Redis hot-path keys + active ZSet
        // membership (the typical state for a live auction that just ended).
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        a.setRelistCount(0);
        Auction saved = auctionRepository.save(a);
        Long auctionId = saved.getId();

        String currentPriceKey = "auction:" + auctionId + ":current_price";
        String rankingKey = "auction:" + auctionId + ":ranking";
        String endTimeKey = "auction:" + auctionId + ":end_time";
        String statusKey = "auction:" + auctionId + ":status";
        String activeZsetKey = "auction:active";

        redis.opsForValue().set(currentPriceKey, "100");
        redis.opsForZSet().add(rankingKey, "42", 100.0);
        redis.opsForValue().set(endTimeKey, "1700000000000");
        redis.opsForValue().set(statusKey, "ENDED");
        redis.opsForZSet().add(activeZsetKey, auctionId.toString(), System.currentTimeMillis());

        // sanity: keys exist
        assertThat(redis.hasKey(currentPriceKey)).isTrue();
        assertThat(redis.hasKey(rankingKey)).isTrue();
        assertThat(redis.opsForZSet().score(activeZsetKey, auctionId.toString())).isNotNull();

        // Act: publish the RE_LISTED event the state-machine would fire.
        eventPublisher.publishEvent(new AuctionReListedEvent(auctionId));

        // Assert (Redis): per-auction keys are gone, ZSet entry removed.
        assertThat(redis.hasKey(currentPriceKey)).isFalse();
        assertThat(redis.hasKey(rankingKey)).isFalse();
        assertThat(redis.hasKey(endTimeKey)).isFalse();
        assertThat(redis.hasKey(statusKey)).isFalse();
        assertThat(redis.opsForZSet().score(activeZsetKey, auctionId.toString())).isNull();

        // Assert (DB): status reset to PENDING, relistCount bumped to 1.
        Auction reloaded = auctionRepository.findById(auctionId).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.PENDING);
        assertThat(reloaded.getRelistCount()).isEqualTo(1);
    }
}
