package com.auction.auctionbackend.error;

/**
 * Runtime exception for recoverable business failures. The {@link GlobalExceptionHandler}
 * converts it into a structured {@link ApiResponse} with the right HTTP status.
 *
 * <p>Use this for any condition where the client's request is well-formed but the
 * domain rule says "no" (insufficient wallet, bid too low, auction already ended, ...).
 * For unexpected / programmer-error exceptions let them bubble up to the
 * catch-all handler.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode code) {
        super(code.getMessage());
        this.errorCode = code;
    }

    public BusinessException(ErrorCode code, String message) {
        super(message);
        this.errorCode = code;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
