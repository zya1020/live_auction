package com.auction.auctionbackend.error;

/**
 * Centralized error code catalog. See design document §9 错误码字典.
 *
 * <p>Each entry maps a business / infrastructure failure to:
 * <ul>
 *   <li>{@code code} – stable, machine-readable integer that clients switch on;</li>
 *   <li>{@code message} – default human-readable message (overridable in BusinessException);</li>
 *   <li>{@code httpStatus} – HTTP status to surface when the error escapes a REST handler.</li>
 * </ul>
 *
 * <p>Codes are grouped by family: 1xxxx validation, 4xxxx business, 41xxx auth,
 * 42xxx rate limit, 5xxxx infrastructure. Always append new codes inside the
 * appropriate family; never recycle a retired value.
 */
public enum ErrorCode {
    OK(0, "成功", 200),

    // 1xxxx — parameter validation
    PARAM_MISSING(10001, "参数缺失", 400),
    PARAM_INVALID(10002, "参数格式错", 400),

    // 4xxxx — business / domain rules
    BID_TOO_LOW(40001, "出价必须高于当前价", 400),
    BID_DEBOUNCED(40002, "手太快了，休息一下", 429),
    AUCTION_NOT_ACTIVE(40003, "拍卖未开始", 409),
    AUCTION_ENDED(40004, "拍卖已结束", 409),
    PRICE_OVER_MAX(40005, "超过封顶价", 400),

    // 40xxx — permission / wallet
    WALLET_INSUFFICIENT(40301, "余额不足", 403),
    FORBIDDEN(40302, "越权操作", 403),

    // 40xxx — not found
    ORDER_NOT_FOUND(40401, "订单不存在", 404),
    AUCTION_NOT_FOUND(40402, "拍卖不存在", 404),
    USER_NOT_FOUND(40403, "用户不存在", 404),

    // 41xxx — auth
    JWT_MISSING(41001, "JWT 缺失或过期", 401),
    JWT_INVALID(41002, "JWT 签名错", 401),
    WS_AUTH_FAILED(41003, "WS 鉴权失败", 401),

    // 42xxx — rate limit
    RATE_LIMIT(42901, "系统拥挤", 429),
    USER_RATE_LIMIT(42902, "用户限流", 429),
    IP_RATE_LIMIT(42903, "IP 限流", 429),

    // 5xxxx — infrastructure
    INTERNAL(50001, "系统繁忙", 500),
    REDIS_DOWN(50002, "Redis 不可用", 503),
    MYSQL_DOWN(50003, "MySQL 不可用", 503),
    LOCK_TIMEOUT(50004, "锁超时", 504);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
