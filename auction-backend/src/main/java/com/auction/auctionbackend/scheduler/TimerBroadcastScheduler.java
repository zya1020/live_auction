package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.ws.dto.TimerMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Periodic clock-sync broadcast for every {@code ACTIVE} auction
 * (plan Task 2.5, design §7.2, decision 5).
 *
 * <p>Every 30 s, walks the {@code auction:active} Z-set (members are
 * auction-id strings, score is the timestamp the auction entered ACTIVE),
 * looks up each auction's current end time in
 * {@code auction:{id}:end_time}, and publishes a {@link TimerMessage} on
 * the auction's {@code ws:auction:{id}:events} channel. The
 * {@code WsBroadcastListener} (Task 2.4) picks the message up and fans it
 * out to STOMP {@code /topic/auction/{id}} on every cluster node.
 *
 * <p><b>Why a record + JSON publish, not a hash.</b> The other broadcast
 * envelopes ({@code BidBroadcast}, {@code BidResponse}) are also JSON
 * objects on the same channel, so the WS client uses a single
 * {@code type} discriminator to switch on them — we follow the same
 * shape to keep the contract uniform. The {@code redisObjectTemplate}
 * bean (see {@code RedissonConfig#redisObjectTemplate}) uses
 * {@code GenericJackson2JsonRedisSerializer} which serialises records
 * the same way it serialises the existing POJOs.
 *
 * <p><b>ZSet lifecycle.</b> The plan originally asked {@code AuctionService#start()}
 * to add to the Z-set, but Task 1.3 drove status transitions through a
 * Spring Statemachine and there is no plain {@code start()} entry point.
 * Membership is therefore maintained in
 * {@code AuctionStateChangeListener#stateChanged}: when {@code newStatus}
 * is {@code ACTIVE} the auction id is added with the transition timestamp
 * as the score; on any transition out of {@code ACTIVE} it is removed.
 * If a node crashes between the Z-set update and the state change, the
 * Z-set will keep the id for at most 30 s (next sweep) and we publish
 * with a null {@code endTimeMs} which the client must treat as a no-op.
 *
 * <p><b>Why 30 s and not the bid-driven 10 s.</b> Decision 5 budgets the
 * bandwidth at ~one TIMER every 30 s per active auction. The
 * {@link Scheduled#fixedRate()} uses milliseconds.
 */
@Component
public class TimerBroadcastScheduler {

    private static final Logger log = LoggerFactory.getLogger(TimerBroadcastScheduler.class);

    /** Z-set of currently-ACTIVE auction ids (members = auctionId string, score = enter-ACTIVE ts). */
    static final String ACTIVE_ZSET_KEY = "auction:active";
    /** Per-auction end-time key (epoch millis as string). Written by {@code BidService} on extension. */
    static final String END_TIME_KEY_PREFIX = "auction:";
    static final String END_TIME_KEY_SUFFIX = ":end_time";
    /** Pub/Sub channel: same pattern the {@code WsBroadcastListener} subscribes to. */
    static final String CHANNEL_PREFIX = "ws:auction:";
    static final String CHANNEL_SUFFIX = ":events";
    /** Cadence (decision 5). */
    static final long FIXED_RATE_MS = 30_000L;

    @Autowired
    private StringRedisTemplate redis;

    /**
     * Named bean from {@code RedissonConfig#redisObjectTemplate} — its
     * {@code GenericJackson2JsonRedisSerializer} serialises the
     * {@link TimerMessage} record as JSON. The field name matches the
     * bean name so Spring resolves it unambiguously (both the default
     * {@code RedisTemplate<Object,Object>} and this one erase to the
     * same generic type at runtime).
     */
    @Autowired
    private RedisTemplate<String, Object> redisObjectTemplate;

    /**
     * Scheduled tick. {@code fixedRate} (not {@code fixedDelay}) so a
     * long-running iteration queues the next tick immediately when this
     * one returns; the iteration is O(active auctions) and trivial so
     * overlap is harmless in practice. The method is package-private to
     * give the unit test direct access without going through the Spring
     * scheduler.
     */
    @Scheduled(fixedRate = FIXED_RATE_MS)
    public void broadcast() {
        Set<String> active = redis.opsForZSet().range(ACTIVE_ZSET_KEY, 0, -1);
        if (active == null || active.isEmpty()) {
            return;
        }
        long serverNowMs = System.currentTimeMillis();
        int published = 0;
        int skipped = 0;
        for (String auctionIdStr : active) {
            String endTimeMsStr = redis.opsForValue()
                .get(END_TIME_KEY_PREFIX + auctionIdStr + END_TIME_KEY_SUFFIX);
            if (endTimeMsStr == null) {
                // Auction not yet in our hot cache (e.g. the state-change
                // listener added the id to the Z-set but BidService has not
                // yet populated end_time). Skip this tick — the next sweep
                // 30 s later will pick it up.
                skipped++;
                continue;
            }
            long endTimeMs;
            try {
                endTimeMs = Long.parseLong(endTimeMsStr);
            } catch (NumberFormatException nfe) {
                log.warn("Skipping auction {}: malformed end_time value '{}'",
                    auctionIdStr, endTimeMsStr);
                skipped++;
                continue;
            }
            Long auctionId;
            try {
                auctionId = Long.valueOf(auctionIdStr);
            } catch (NumberFormatException nfe) {
                log.warn("Skipping Z-set member '{}': not a numeric auction id", auctionIdStr);
                skipped++;
                continue;
            }
            TimerMessage msg = TimerMessage.of(auctionId, serverNowMs, endTimeMs);
            String channel = CHANNEL_PREFIX + auctionIdStr + CHANNEL_SUFFIX;
            try {
                redisObjectTemplate.convertAndSend(channel, msg);
                published++;
            } catch (RuntimeException pubSubErr) {
                // Pub/Sub is best-effort; clients resync on reconnect.
                log.error("TIMER broadcast failed: channel={}, auctionId={}", channel, auctionId, pubSubErr);
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("TIMER tick: published={} skipped={} active={}",
                published, skipped, active.size());
        }
    }
}
