package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;

/**
 * 5-second polling fallback for the auto-extend / auto-end logic
 * (plan Task 2.6, design §8.2).
 *
 * <p><b>Why this exists.</b> The intended flow is that {@code BidService}
 * (Task 2.3) drives the auction to {@code ENDED} when the {@code EXTEND_WINDOW}
 * (10s before end) is hit, by sending the {@link Auction.Event#END} event to
 * the state machine. If that handler is bypassed (cluster failover, node
 * crashed between Redis end_time update and event send, …) the auction would
 * sit in the Z-set forever. This scheduler is the safety net: every 5 s it
 * walks the {@code auction:active} Z-set, and for any auction whose
 * {@code end_time} has elapsed AND whose last bid is older than
 * {@link #RECENT_BID_GRACE_MS}, it forces the row to {@code ENDED} and
 * removes the id from the Z-set.
 *
 * <p><b>Implementation note (Option A).</b> The "proper" path would be to
 * drive a state-machine transition (see
 * {@code AuctionStateMachineService#sendEvent}), which would require
 * re-seeding the {@code hasAnyBid} extended-state flag before sending
 * {@link Auction.Event#END} so the mutually exclusive ENDED/UNSOLD guards
 * can pick. That is more code, and this is a fallback that should be
 * exceptional; we inline the same persistence side effects the state-change
 * listener would perform (status + actualEndTime + Z-set removal). When the
 * state machine is the only legitimate source of truth in a future task
 * this can be swapped to call {@code AuctionStateMachineService}.
 *
 * <p><b>Last-bid signal.</b> We look at {@code auction:{id}:last_bid_time}
 * (epoch millis as string) — a hot-cache entry BidService would write on
 * every successful bid. If the key is missing (early-task project state, or
 * a bid race that cleared the key) we treat it as "no recent bid" and let
 * the fallback fire, which is the safe direction.
 */
@Component
public class AuctionExtendFallbackScheduler {

    private static final Logger log = LoggerFactory.getLogger(AuctionExtendFallbackScheduler.class);

    /** Z-set of currently-ACTIVE auction ids (members = auctionId string). */
    static final String ACTIVE_ZSET_KEY = "auction:active";
    /** Per-auction end-time key (epoch millis as string). */
    static final String END_TIME_KEY_PREFIX = "auction:";
    static final String END_TIME_KEY_SUFFIX = ":end_time";
    /** Per-auction last-bid timestamp key (epoch millis as string). */
    static final String LAST_BID_KEY_PREFIX = "auction:";
    static final String LAST_BID_KEY_SUFFIX = ":last_bid_time";
    /** Cadence: every 5 seconds (design §8.2). */
    static final long FIXED_RATE_MS = 5_000L;
    /**
     * If a bid landed in this window before the end-time check, the
     * BID/EXTEND handler is expected to take over and we stay out of the way.
     */
    static final long RECENT_BID_GRACE_MS = 5_000L;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private AuctionRepository auctionRepository;

    /**
     * Scheduled tick. Package-private so the integration test can drive
     * it directly without booting the Spring scheduler.
     */
    @Scheduled(fixedRate = FIXED_RATE_MS)
    public void check() {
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
        long now = System.currentTimeMillis();
        int forced = 0;
        int skipped = 0;
        for (String auctionIdStr : active) {
            try {
                if (forceEndIfElapsed(auctionIdStr, now)) {
                    forced++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException perAuctionErr) {
                // One bad auction must not stop the sweep. Log and continue;
                // the next 5 s tick will retry.
                log.warn("Fallback end failed for auction {}: {}",
                    auctionIdStr, perAuctionErr.getMessage());
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("Extend-fallback tick: forced={} skipped={} active={}",
                forced, skipped, active.size());
        }
    }

    /**
     * Force-transition a single auction id when its end_time has elapsed
     * and no bid landed inside the recent-bid grace window. Returns
     * {@code true} if a transition was performed, {@code false} if the
     * auction was skipped (still running, or a recent bid is in flight).
     */
    @Transactional
    boolean forceEndIfElapsed(String auctionIdStr, long nowMs) {
        Long auctionId;
        try {
            auctionId = Long.valueOf(auctionIdStr);
        } catch (NumberFormatException nfe) {
            log.warn("Skipping Z-set member '{}': not a numeric auction id", auctionIdStr);
            return false;
        }

        String endTimeStr = redis.opsForValue()
            .get(END_TIME_KEY_PREFIX + auctionIdStr + END_TIME_KEY_SUFFIX);
        if (endTimeStr == null) {
            // end_time hasn't been seeded (state changed but BidService
            // never wrote the cache). Skip; the next sweep will retry.
            return false;
        }
        long endTimeMs;
        try {
            endTimeMs = Long.parseLong(endTimeStr);
        } catch (NumberFormatException nfe) {
            log.warn("Skipping auction {}: malformed end_time value '{}'",
                auctionIdStr, endTimeStr);
            return false;
        }
        if (nowMs < endTimeMs) {
            // Still in its normal running window — the bid handler is in charge.
            return false;
        }

        // end_time elapsed. If a bid landed inside the grace window, give
        // the BID/EXTEND handler a chance to drive the transition itself.
        String lastBidStr = redis.opsForValue()
            .get(LAST_BID_KEY_PREFIX + auctionIdStr + LAST_BID_KEY_SUFFIX);
        long lastBidMs = 0L;
        if (lastBidStr != null) {
            try {
                lastBidMs = Long.parseLong(lastBidStr);
            } catch (NumberFormatException nfe) {
                log.warn("Auction {}: malformed last_bid_time value '{}'",
                    auctionIdStr, lastBidStr);
                // Treat as "no recent bid" and fall through.
            }
        }
        if (lastBidMs > nowMs - RECENT_BID_GRACE_MS) {
            return false;
        }

        Auction auction = auctionRepository.findById(auctionId).orElse(null);
        if (auction == null) {
            // Row missing — clean up the Z-set so we don't loop forever.
            log.warn("Auction {} in Z-set but missing from DB; removing", auctionId);
            try {
                redis.opsForZSet().remove(ACTIVE_ZSET_KEY, auctionIdStr);
            } catch (RuntimeException zsetErr) {
                log.warn("Failed to remove stale Z-set member {}: {}",
                    auctionIdStr, zsetErr.getMessage());
            }
            return false;
        }
        if (auction.getStatus() != Auction.Status.ACTIVE) {
            // Already ended (or cancelled) by another path. Just clean the
            // Z-set so the timer scheduler stops broadcasting on it.
            try {
                redis.opsForZSet().remove(ACTIVE_ZSET_KEY, auctionIdStr);
            } catch (RuntimeException zsetErr) {
                log.warn("Failed to remove Z-set member {}: {}",
                    auctionIdStr, zsetErr.getMessage());
            }
            return false;
        }

        auction.setStatus(Auction.Status.ENDED);
        auction.setActualEndTime(Instant.now());
        auctionRepository.save(auction);
        try {
            redis.opsForZSet().remove(ACTIVE_ZSET_KEY, auctionIdStr);
        } catch (RuntimeException zsetErr) {
            log.warn("Failed to remove Z-set member {} after force-end: {}",
                auctionIdStr, zsetErr.getMessage());
        }
        log.info("Fallback force-ended auction {} (endTimeMs={} lastBidMs={} nowMs={})",
            auctionId, endTimeMs, lastBidMs, nowMs);
        return true;
    }
}
