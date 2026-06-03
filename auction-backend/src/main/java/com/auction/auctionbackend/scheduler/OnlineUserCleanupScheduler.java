package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.ws.OnlineUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 30-second sweeper that evicts stale heartbeats from every active
 * auction's online-users ZSet (plan Task 2.7, design §7.4).
 *
 * <p>Iterates the {@code auction:active} ZSet — the same membership the
 * timer broadcast scheduler and the auto-extend fallback scheduler walk —
 * and calls {@link OnlineUserService#cleanup(Long, long)} with a 30 s
 * threshold on each. This guarantees the online-user count is eventually
 * accurate without requiring the WebSocket layer to publish explicit
 * "disconnected" events.
 */
@Component
public class OnlineUserCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(OnlineUserCleanupScheduler.class);

    /** Same ZSet the rest of the schedulers walk. */
    static final String ACTIVE_ZSET_KEY = "auction:active";
    /** Sweep cadence: every 30 seconds. */
    static final long FIXED_RATE_MS = 30_000L;
    /** Stale-heartbeat threshold: 30 seconds. */
    static final long THRESHOLD_MS = 30_000L;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private OnlineUserService onlineUserService;

    /**
     * Scheduled tick. Package-private so the integration test can drive
     * it directly without waiting on the 30 s fixed-rate cadence.
     */
    @Scheduled(fixedRate = FIXED_RATE_MS)
    public void cleanup() {
        Set<String> active;
        try {
            active = redis.opsForZSet().range(ACTIVE_ZSET_KEY, 0, -1);
        } catch (RuntimeException redisErr) {
            log.warn("auction:active ZSet read failed: {}", redisErr.getMessage());
            return;
        }
        if (active == null || active.isEmpty()) {
            return;
        }
        int touched = 0;
        for (String auctionIdStr : active) {
            try {
                onlineUserService.cleanup(Long.valueOf(auctionIdStr), THRESHOLD_MS);
                touched++;
            } catch (RuntimeException perAuctionErr) {
                // One bad auction must not stop the sweep. Log and continue;
                // the next 30 s tick will retry.
                log.warn("Online-user cleanup failed for auction {}: {}",
                    auctionIdStr, perAuctionErr.getMessage());
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("Online-user cleanup tick: touched={} active={}", touched, active.size());
        }
    }
}
