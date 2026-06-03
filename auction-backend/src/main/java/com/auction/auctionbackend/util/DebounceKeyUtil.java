package com.auction.auctionbackend.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Generates a deterministic per-(auction, user, 2-second-window) key used by
 * {@code BidService} to deduplicate rapid-fire bids (decision 19, plan Task 2.3).
 *
 * <p>Formula: {@code MD5(auctionId + ":" + userId + ":" + (now_ms / 2000))}.
 * <ul>
 *   <li>MD5 is sufficient: collisions would only allow an attacker to suppress
 *       their own legitimate bid within the same 2-second bucket — they would
 *       still be rate-limited by the same Redis SETNX the bucket is keyed
 *       against, so the attack buys nothing.</li>
 *   <li>The 2-second window is the user-facing debounce; the DB-level
 *       UNIQUE(auction_id, user_id, debounce_key, created_at) index (V4
 *       migration) is the millisecond-precise safety net against clock skew /
 *       Redis outages.</li>
 * </ul>
 */
public final class DebounceKeyUtil {

    private DebounceKeyUtil() {
    }

    public static String compute(Long auctionId, Long userId, long nowMs) {
        long bucket = nowMs / 2_000L;
        String raw = auctionId + ":" + userId + ":" + bucket;
        return md5Hex(raw);
    }

    private static String md5Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            // MD5 is mandated by the JLS to exist in every JRE.
            throw new IllegalStateException("MD5 not available", e);
        }
    }
}
