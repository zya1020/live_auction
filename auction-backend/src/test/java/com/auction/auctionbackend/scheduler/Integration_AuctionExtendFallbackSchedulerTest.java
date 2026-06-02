package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@link AuctionExtendFallbackScheduler}
 * (plan Task 2.6, design §8.2). Boosts the full Spring context against the
 * running docker-compose MySQL/Redis, then seeds the
 * {@code auction:active} Z-set + {@code end_time} / {@code last_bid_time}
 * keys directly to simulate the BID handler being unavailable, and verifies
 * the scheduler force-transitions the row to {@code ENDED}.
 *
 * <p>The test does <em>not</em> let Spring's {@code @Scheduled} fire the
 * {@code check()} method — it calls the package-private entry point
 * directly, so the assertions run deterministically inside the test method
 * without waiting on the 5 s fixed-rate cadence.
 */
class Integration_AuctionExtendFallbackSchedulerTest extends AbstractIntegrationTest {

    @Autowired AuctionExtendFallbackScheduler scheduler;
    @Autowired AuctionRepository auctionRepository;
    @Autowired UserRepository userRepository;
    @Autowired StringRedisTemplate redis;

    /** All Z-set members and Redis cache keys touched by the test, for cleanup. */
    private final java.util.List<Long> auctionIdsToCleanup = new java.util.ArrayList<>();

    @AfterEach
    void cleanupRedis() {
        for (Long id : auctionIdsToCleanup) {
            redis.delete("auction:" + id + ":end_time");
            redis.delete("auction:" + id + ":last_bid_time");
            redis.opsForZSet().remove("auction:active", id.toString());
        }
        auctionIdsToCleanup.clear();
    }

    @Test
    void forces_end_when_endTime_passed_and_no_recent_bid() {
        // Arrange: persisted ACTIVE auction, end_time already in the past
        // by 1 s, no recent bid. Seed the Redis cache the scheduler reads.
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        auction.setSellerId(host.getId());
        auction.setEndTime(Instant.now().minusSeconds(1));
        auction = auctionRepository.save(auction);
        auctionIdsToCleanup.add(auction.getId());

        long endTimeMs = System.currentTimeMillis() - 1_000L;
        long lastBidMs = System.currentTimeMillis() - 10_000L; // 10 s ago
        redis.opsForValue().set(
            "auction:" + auction.getId() + ":end_time", Long.toString(endTimeMs));
        redis.opsForValue().set(
            "auction:" + auction.getId() + ":last_bid_time", Long.toString(lastBidMs));
        redis.opsForZSet().add("auction:active", auction.getId().toString(),
            System.currentTimeMillis());

        // Act: drive the scheduler directly (no waiting on the 5 s cadence).
        scheduler.check();

        // Assert: the row is ENDED with a populated actualEndTime, and the
        // id is no longer in the active Z-set.
        Auction reloaded = auctionRepository.findById(auction.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ENDED);
        assertThat(reloaded.getActualEndTime()).isNotNull();

        Set<String> remainingActive = redis.opsForZSet().range("auction:active", 0, -1);
        assertThat(remainingActive)
            .as("force-ended auction must be removed from auction:active")
            .doesNotContain(auction.getId().toString());
    }

    @Test
    void skips_auction_within_grace_window_recent_bid() {
        // Arrange: ACTIVE auction, end_time elapsed, BUT a bid landed
        // 1 s ago — well inside the 5 s grace window. The scheduler must
        // stay out of the way so the BID/EXTEND handler can drive the end.
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        auction.setSellerId(host.getId());
        auction.setEndTime(Instant.now().minusSeconds(2));
        auction = auctionRepository.save(auction);
        auctionIdsToCleanup.add(auction.getId());

        long endTimeMs = System.currentTimeMillis() - 2_000L;
        long lastBidMs = System.currentTimeMillis() - 1_000L; // 1 s ago
        redis.opsForValue().set(
            "auction:" + auction.getId() + ":end_time", Long.toString(endTimeMs));
        redis.opsForValue().set(
            "auction:" + auction.getId() + ":last_bid_time", Long.toString(lastBidMs));
        redis.opsForZSet().add("auction:active", auction.getId().toString(),
            System.currentTimeMillis());

        // Act
        scheduler.check();

        // Assert: status untouched, still in the Z-set.
        Auction reloaded = auctionRepository.findById(auction.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ACTIVE);
        assertThat(reloaded.getActualEndTime()).isNull();

        Set<String> remainingActive = redis.opsForZSet().range("auction:active", 0, -1);
        assertThat(remainingActive).contains(auction.getId().toString());
    }

    @Test
    void skips_auction_still_within_end_time() {
        // Arrange: end_time is in the future — normal running window.
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        auction.setSellerId(host.getId());
        auction.setEndTime(Instant.now().plusSeconds(120));
        auction = auctionRepository.save(auction);
        auctionIdsToCleanup.add(auction.getId());

        long endTimeMs = System.currentTimeMillis() + 120_000L;
        redis.opsForValue().set(
            "auction:" + auction.getId() + ":end_time", Long.toString(endTimeMs));
        // No last_bid_time — proves the "no recent bid" branch doesn't
        // fire when end_time is still in the future.
        redis.opsForZSet().add("auction:active", auction.getId().toString(),
            System.currentTimeMillis());

        // Act
        scheduler.check();

        // Assert
        Auction reloaded = auctionRepository.findById(auction.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ACTIVE);
    }
}
