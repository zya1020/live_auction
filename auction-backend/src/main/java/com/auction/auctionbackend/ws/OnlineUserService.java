package com.auction.auctionbackend.ws;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Per-auction online-user presence backed by a Redis ZSet
 * (plan Task 2.7, design §7.4).
 *
 * <p>Members are userId strings and the score is the last-heartbeat
 * epoch-millis from {@link System#currentTimeMillis()}. The companion
 * {@link com.auction.auctionbackend.scheduler.OnlineUserCleanupScheduler}
 * sweeps every 30 s and evicts any user whose score is older than the
 * 30-second heartbeat window — i.e. whose WebSocket / STOMP heart has
 * stopped arriving.
 *
 * <p>This service is intentionally <em>write-only</em> with respect to
 * cleanup: callers do not need to remove themselves on disconnect, because
 * the heartbeat cadence plus the periodic sweep gives us a self-healing
 * presence map.
 */
@Service
public class OnlineUserService {

    @Autowired
    private StringRedisTemplate redis;

    /** Per-auction online-users ZSet key. */
    public static final String KEY_PREFIX = "auction:";
    public static final String KEY_SUFFIX = ":online_users";

    /**
     * Record a client heartbeat. ZADD with the current epoch-millis as
     * the score so a re-heartbeat just refreshes the same member (idempotent).
     */
    public void heartbeat(Long auctionId, Long userId) {
        String key = key(auctionId);
        redis.opsForZSet().add(key, userId.toString(), System.currentTimeMillis());
    }

    /** Current number of distinct online users for an auction. */
    public Long countOnline(Long auctionId) {
        return redis.opsForZSet().zCard(key(auctionId));
    }

    /**
     * Evict users whose last heartbeat is older than {@code thresholdMs}
     * milliseconds from "now". Returns the number of members removed.
     */
    public Long cleanup(Long auctionId, long thresholdMs) {
        long cutoff = System.currentTimeMillis() - thresholdMs;
        return redis.opsForZSet().removeRangeByScore(key(auctionId), 0, cutoff);
    }

    /** Build the per-auction ZSet key. Visible to the scheduler and tests. */
    public static String key(Long auctionId) {
        return KEY_PREFIX + auctionId + KEY_SUFFIX;
    }
}
