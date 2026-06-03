package com.auction.auctionbackend.rate;

import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.error.RateLimitException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration coverage for {@link RateLimiterService} (plan Task 2.8, design §7.5).
 *
 * <p>Boots the full Spring context against the docker-compose Redis so the
 * Redisson token-bucket Lua scripts actually run end-to-end.
 *
 * <p>Production defaults are 1000 QPS / 1 token per 2 s, but those values
 * make the "exceeds the cap" assertion non-deterministic on a normal dev
 * box — 1000 sequential {@code tryAcquire()} round-trips take longer than
 * 1 s, by which time the bucket has already refilled. The class-level
 * {@link TestPropertySource} shrinks the rates to 2 QPS / 1 token per 3 s
 * for the duration of the test so the throw path becomes observable
 * without monkey-patching the Lua scripts.
 *
 * <p>To keep tests independent each scenario uses a fresh
 * {@code (auctionId, userId)} pair and the {@code @AfterEach} hook deletes the
 * Redisson rate-limiter keys it touched (Redisson stores 4 keys per limiter:
 * the config hash plus {@code :value} / {@code :permits} / {@code :wait}).
 */
@TestPropertySource(properties = {
    "rateLimiter.auction-qps=2",
    "rateLimiter.user-interval-seconds=3"
})
class Integration_RateLimiterServiceTest extends AbstractIntegrationTest {

    @Autowired RateLimiterService rateLimiterService;
    @Autowired RedissonClient redisson;

    private final java.util.List<String> keysToDelete = new java.util.ArrayList<>();

    @AfterEach
    void cleanupRedis() {
        for (String key : keysToDelete) {
            // Wipe the limiter's main key + all internal subkeys ({key}:* pattern).
            redisson.getKeys().deleteByPattern(key);
            redisson.getKeys().deleteByPattern(key + ":*");
            redisson.getKeys().deleteByPattern("{" + key + "}*");
        }
        keysToDelete.clear();
    }

    @Test
    void configured_rates_match_test_override() {
        // Sanity check: the @TestPropertySource override is what makes the
        // deterministic "exceeds cap" test below possible.
        assertThat(rateLimiterService.getAuctionQps()).isEqualTo(2L);
        assertThat(rateLimiterService.getUserIntervalSeconds()).isEqualTo(3L);
    }

    @Test
    void per_auction_allows_burst_under_cap() {
        long auctionId = 30001L;
        trackAuctionKey(auctionId);

        // 2 QPS cap, 1 call must succeed.
        rateLimiterService.checkAuctionQps(auctionId);
    }

    @Test
    void per_auction_throws_RATE_LIMIT_when_cap_exceeded() {
        long auctionId = 30002L;
        trackAuctionKey(auctionId);

        // Drain the 2-QPS bucket — the third call inside the same second throws.
        rateLimiterService.checkAuctionQps(auctionId);
        rateLimiterService.checkAuctionQps(auctionId);
        assertThatThrownBy(() -> rateLimiterService.checkAuctionQps(auctionId))
            .isInstanceOf(RateLimitException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.RATE_LIMIT);
    }

    @Test
    void per_auction_retryAfter_is_one_second() {
        long auctionId = 30003L;
        trackAuctionKey(auctionId);

        rateLimiterService.checkAuctionQps(auctionId);
        rateLimiterService.checkAuctionQps(auctionId);
        assertThatThrownBy(() -> rateLimiterService.checkAuctionQps(auctionId))
            .isInstanceOfSatisfying(RateLimitException.class, e ->
                assertThat(e.getRetryAfter()).isEqualTo(1));
    }

    @Test
    void per_user_allows_first_call_then_blocks_for_interval() {
        long userId = 40001L;
        long auctionId = 30004L;
        trackUserKey(userId, auctionId);

        // First call inside a fresh 3 s window succeeds.
        rateLimiterService.checkUserQps(userId, auctionId);
        // Second call inside the same window throws USER_RATE_LIMIT.
        assertThatThrownBy(() -> rateLimiterService.checkUserQps(userId, auctionId))
            .isInstanceOf(RateLimitException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.USER_RATE_LIMIT);
    }

    @Test
    void per_user_retryAfter_matches_interval() {
        long userId = 40002L;
        long auctionId = 30005L;
        trackUserKey(userId, auctionId);

        rateLimiterService.checkUserQps(userId, auctionId);
        assertThatThrownBy(() -> rateLimiterService.checkUserQps(userId, auctionId))
            .isInstanceOfSatisfying(RateLimitException.class, e ->
                assertThat(e.getRetryAfter()).isEqualTo(3));
    }

    @Test
    void per_user_isolated_per_auction_pair() {
        long userId = 40003L;
        long auctionA = 30006L;
        long auctionB = 30007L;
        trackUserKey(userId, auctionA);
        trackUserKey(userId, auctionB);

        // Burn the bucket for auctionA — auctionB must still let the same user through.
        rateLimiterService.checkUserQps(userId, auctionA);
        rateLimiterService.checkUserQps(userId, auctionB);

        assertThatThrownBy(() -> rateLimiterService.checkUserQps(userId, auctionA))
            .isInstanceOf(RateLimitException.class);
        assertThatThrownBy(() -> rateLimiterService.checkUserQps(userId, auctionB))
            .isInstanceOf(RateLimitException.class);
    }

    private void trackAuctionKey(long auctionId) {
        keysToDelete.add("rate:auction:" + auctionId);
    }

    private void trackUserKey(long userId, long auctionId) {
        keysToDelete.add("rate:user:" + userId + ":auction:" + auctionId);
    }
}
