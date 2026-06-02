package com.auction.auctionbackend.rate;

import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.error.RateLimitException;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateIntervalUnit;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Token-bucket rate limiter backed by Redisson's {@link RRateLimiter}
 * (plan Task 2.8, design §7.5).
 *
 * <p>Two policies sit side-by-side in front of every bid:
 * <ul>
 *   <li>{@link #checkAuctionQps(Long)} — {@code rateLimiter.auction-qps} tokens/second
 *       per auction (default 1000), protects the hot path from a runaway
 *       client storm or thundering-herd broadcast amplification. Throws
 *       {@link RateLimitException} with {@link ErrorCode#RATE_LIMIT} and
 *       {@code retryAfter=1 s}.</li>
 *   <li>{@link #checkUserQps(Long, Long)} — 1 token per
 *       {@code rateLimiter.user-interval-seconds} seconds (default 2 s) per
 *       {@code (userId, auctionId)} pair, complements the {@code BidService}
 *       SETNX debounce by surviving Redis-key TTL gaps and multi-node parallel
 *       hits. Throws with {@link ErrorCode#USER_RATE_LIMIT} and
 *       {@code retryAfter = user-interval-seconds}.</li>
 * </ul>
 *
 * <p>The two thresholds are exposed as {@code @Value} so integration tests
 * can shrink them to deterministic values (e.g. 1 QPS / 5 s) without
 * monkey-patching Redisson's Lua scripts.
 *
 * <p>{@code trySetRate(...)} is idempotent — Redisson stores the rate/interval
 * config in Redis on first call and is a no-op on subsequent calls — so
 * invoking it per request is safe (and avoids a bootstrap step that would
 * otherwise have to iterate all live auctions on startup).
 *
 * <p>TODO(2.8-wiring): {@code BidService.bid()} (Task 2.3) was implemented
 * before this service existed and does not yet call the two checks. The
 * 1-line wiring (add {@code @Autowired RateLimiterService rateLimiter;} +
 * two calls at the top of {@code bid()}) is intentionally deferred to a
 * follow-up so this task stays scoped to the limiter itself.
 */
@Service
public class RateLimiterService {

    /** Per-auction QPS cap (design: 1000 / s). */
    private final long auctionQps;
    /** Per-user-per-auction cooldown in seconds (design: 2 s). */
    private final long userIntervalSeconds;

    private static final String AUCTION_KEY_PREFIX = "rate:auction:";
    private static final String USER_KEY_PREFIX = "rate:user:";

    @Autowired
    private RedissonClient redisson;

    @Autowired
    public RateLimiterService(
            @Value("${rateLimiter.auction-qps:1000}") long auctionQps,
            @Value("${rateLimiter.user-interval-seconds:2}") long userIntervalSeconds) {
        this.auctionQps = auctionQps;
        this.userIntervalSeconds = userIntervalSeconds;
    }

    /** Visible to tests that need to read the configured rate. */
    public long getAuctionQps() {
        return auctionQps;
    }

    /** Visible to tests that need to read the configured interval. */
    public long getUserIntervalSeconds() {
        return userIntervalSeconds;
    }

    /**
     * Burn one token from the per-auction bucket. Throws
     * {@link RateLimitException} ({@link ErrorCode#RATE_LIMIT}, retry after 1 s)
     * when the bucket is empty.
     */
    public void checkAuctionQps(Long auctionId) {
        RRateLimiter limiter = redisson.getRateLimiter(AUCTION_KEY_PREFIX + auctionId);
        // Idempotent: stored in Redis on first call, skipped after.
        limiter.trySetRate(RateType.OVERALL, auctionQps, 1, RateIntervalUnit.SECONDS);
        if (!limiter.tryAcquire()) {
            throw new RateLimitException(ErrorCode.RATE_LIMIT, 1);
        }
    }

    /**
     * Burn one token from the per-{@code (userId, auctionId)} bucket. Throws
     * {@link RateLimitException} ({@link ErrorCode#USER_RATE_LIMIT},
     * retry after {@code userIntervalSeconds}) when the user has bid inside
     * the cooldown window.
     */
    public void checkUserQps(Long userId, Long auctionId) {
        RRateLimiter limiter = redisson.getRateLimiter(
            USER_KEY_PREFIX + userId + ":auction:" + auctionId);
        limiter.trySetRate(RateType.OVERALL, 1, userIntervalSeconds, RateIntervalUnit.SECONDS);
        if (!limiter.tryAcquire()) {
            throw new RateLimitException(ErrorCode.USER_RATE_LIMIT, (int) userIntervalSeconds);
        }
    }
}
