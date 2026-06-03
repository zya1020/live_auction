package com.auction.auctionbackend.util;

import org.slf4j.MDC;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Trace-id generation, MDC binding, and header name constants (design §11.3,
 * plan Task 5.1).
 *
 * <p>Format: 32-char lowercase hex (MD5 of a random UUID). The design
 * rationale for the MD5 step is collision resistance — we keep the
 * "MD5 简版" wording from the design doc — rather than the (already unique)
 * UUID itself, so all ids are a uniform length.
 *
 * <p>Bound to {@link MDC} under key {@link #KEY} so that the logstash
 * encoder surfaces it as a top-level {@code "traceId"} field (see
 * {@code logback-spring.xml}).
 */
public final class TraceIdUtil {

    /** MDC key — must match {@code includeMdcKeyName} in logback-spring.xml. */
    public static final String KEY = "traceId";

    /** Inbound / outbound HTTP header (camelCase per X- header convention). */
    public static final String HEADER = "X-Trace-Id";

    /** STOMP CONNECT native header. */
    public static final String STOMP_HEADER = "traceId";

    private TraceIdUtil() {
    }

    /**
     * Generate a fresh 32-char hex trace id. Distinct calls return distinct
     * values with overwhelming probability.
     */
    public static String generate() {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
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

    /**
     * Extract a trace id from a raw header value. Returns a freshly generated
     * id when the input is {@code null}, blank, or unreasonably long. This is
     * the round-trip helper used by both HTTP and STOMP interceptors.
     *
     * <p>Length cap (64) defends against header-injection / log-injection
     * attacks that try to ship a 1 MB id through MDC into the JSON log line.
     */
    public static String extract(String headerValue) {
        if (headerValue == null) {
            return generate();
        }
        String trimmed = headerValue.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            return generate();
        }
        return trimmed;
    }

    /** Put a trace id into MDC. No-op if {@code value} is {@code null}. */
    public static void put(String value) {
        if (value != null) {
            MDC.put(KEY, value);
        }
    }

    /** Current MDC trace id, or {@code null} if none. */
    public static String current() {
        return MDC.get(KEY);
    }

    /** Remove the trace id from MDC. Safe to call when none is set. */
    public static void clear() {
        MDC.remove(KEY);
    }
}
