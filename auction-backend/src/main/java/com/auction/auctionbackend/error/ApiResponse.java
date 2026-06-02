package com.auction.auctionbackend.error;

/**
 * Standard envelope for every REST response.
 *
 * <p>{@code code == 0} indicates success; any non-zero value is a stable
 * {@link ErrorCode} code. The {@code message} is human-readable and may be
 * localized client-side.
 *
 * @param <T> payload type for success responses
 */
public record ApiResponse<T>(int code, String message, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "成功", data);
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }
}
