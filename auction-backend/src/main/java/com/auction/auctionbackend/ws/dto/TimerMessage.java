package com.auction.auctionbackend.ws.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Server-side clock-sync message broadcast every 30 s while an auction is
 * {@code ACTIVE} (plan Task 2.5, design §7.2, decision 5).
 *
 * <p>Front-ends use {@link #serverNowMs()} to correct their local clock skew
 * against {@link System#currentTimeMillis()} and {@link #endTimeMs()} to
 * recompute the remaining-seconds counter without trusting the first BID
 * broadcast as the time origin. Pub/Sub channel:
 * {@code ws:auction:{auctionId}:events} (same as {@code BidBroadcast}).
 *
 * <p>Record shape mirrors the project's existing JSON-serialised broadcast
 * envelopes ({@code BidBroadcast}, {@code BidResponse}); the
 * {@code redisObjectTemplate} bean in {@code RedissonConfig} uses
 * {@code GenericJackson2JsonRedisSerializer} which serialises records
 * identically to POJOs.
 *
 * @param type         always {@code "TIMER"} — discriminator for the WS
 *                     client (matches {@code BidBroadcast#type} convention).
 * @param auctionId    the active auction this sync applies to.
 * @param serverNowMs  server's {@code currentTimeMillis()} at broadcast time.
 * @param endTimeMs    the auction's current end time in epoch millis (may
 *                     already include a decision-3 extension; see
 *                     {@code BidService#bid}).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TimerMessage(
    String type,
    Long auctionId,
    Long serverNowMs,
    Long endTimeMs
) {
    /** Convenience factory used by {@code TimerBroadcastScheduler}. */
    public static TimerMessage of(Long auctionId, long serverNowMs, long endTimeMs) {
        return new TimerMessage("TIMER", auctionId, serverNowMs, endTimeMs);
    }
}
