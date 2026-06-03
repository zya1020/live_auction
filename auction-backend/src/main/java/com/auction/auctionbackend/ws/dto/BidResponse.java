package com.auction.auctionbackend.ws.dto;

import java.math.BigDecimal;

/**
 * Error envelope pushed to the bidder's private {@code /user/queue/errors}
 * STOMP destination when the server rejects a bid (plan Task 2.3).
 *
 * <p>The room-level BID / EXTEND broadcasts (carrying the new leader, price,
 * extended end time, ...) flow through Redis Pub/Sub and never come back
 * through this class.
 */
public class BidResponse {

    private int code;
    private String message;
    private Long auctionId;
    private Long userId;
    private BigDecimal currentPrice;

    public BidResponse() {
    }

    public BidResponse(int code, String message, Long auctionId, Long userId, BigDecimal currentPrice) {
        this.code = code;
        this.message = message;
        this.auctionId = auctionId;
        this.userId = userId;
        this.currentPrice = currentPrice;
    }

    public static BidResponse error(int code, String message) {
        return new BidResponse(code, message, null, null, null);
    }

    public static BidResponse error(int code, String message, Long auctionId, Long userId) {
        return new BidResponse(code, message, auctionId, userId, null);
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public BigDecimal getCurrentPrice() {
        return currentPrice;
    }

    public void setCurrentPrice(BigDecimal currentPrice) {
        this.currentPrice = currentPrice;
    }
}
