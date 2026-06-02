package com.auction.auctionbackend.error;

/**
 * Rate-limit failure thrown by {@code RateLimiterService} (plan Task 2.8, design §7.5).
 *
 * <p>Conceptually a {@link BusinessException}, but it carries an extra
 * {@code retryAfter} (seconds) so {@link GlobalExceptionHandler} can populate
 * the HTTP {@code Retry-After} response header per RFC 9110. Clients use this
 * value to back off without hammering the server on the next tick.
 *
 * <p>The default messages live in {@link ErrorCode}: {@link ErrorCode#RATE_LIMIT}
 * for the per-auction cap (1000 QPS) and {@link ErrorCode#USER_RATE_LIMIT} for the
 * per-user-per-auction cap (1 bid / 2 s).
 */
public class RateLimitException extends BusinessException {

    /** Number of seconds the client should wait before retrying. */
    private final int retryAfter;

    public RateLimitException(ErrorCode code, int retryAfter) {
        super(code);
        this.retryAfter = retryAfter;
    }

    public RateLimitException(ErrorCode code, int retryAfter, String message) {
        super(code, message);
        this.retryAfter = retryAfter;
    }

    public int getRetryAfter() {
        return retryAfter;
    }
}
