package com.auction.auctionbackend.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Single point of entry for translating exceptions into {@link ApiResponse} payloads.
 *
 * <p>Order matters only insofar as Spring picks the most specific match: subclasses of
 * {@link BusinessException} are handled first, then bean validation, then the catch-all.
 * Anything reaching the catch-all is logged at ERROR — it represents an unexpected
 * server-side failure that operators should investigate via the trace id.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(RateLimitException.class)
    public ResponseEntity<ApiResponse<Object>> handle(RateLimitException e) {
        // Rate-limit hits get a 429 + Retry-After header per RFC 9110 so clients can
        // back off instead of polling. Handled before BusinessException so the more
        // specific subtype wins.
        ErrorCode ec = e.getErrorCode();
        return ResponseEntity.status(429)
            .header("Retry-After", String.valueOf(e.getRetryAfter()))
            .body(ApiResponse.error(ec.getCode(), e.getMessage()));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Object>> handle(BusinessException e) {
        ErrorCode ec = e.getErrorCode();
        return ResponseEntity.status(ec.getHttpStatus())
            .body(ApiResponse.error(ec.getCode(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleValidation(MethodArgumentNotValidException e) {
        // Surfacing the raw binding message is fine for dev; tighten to a field map once
        // the API contract is published.
        return ResponseEntity.badRequest()
            .body(ApiResponse.error(ErrorCode.PARAM_INVALID.getCode(), e.getBindingResult().toString()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleAny(Exception e) {
        log.error("Unexpected error", e);
        return ResponseEntity.status(500)
            .body(ApiResponse.error(ErrorCode.INTERNAL.getCode(), "系统繁忙"));
    }
}
