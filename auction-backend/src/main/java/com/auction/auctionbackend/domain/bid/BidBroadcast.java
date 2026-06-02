package com.auction.auctionbackend.domain.bid;

import java.math.BigDecimal;

/**
 * Pub/Sub envelope serialised by {@code BidService} onto
 * {@code ws:auction:{auctionId}:events} (plan Task 2.3). Consumed by
 * {@code WsBroadcastListener} (Task 2.4) which fans it out to
 * {@code /topic/auction/{id}} on every node.
 *
 * <p>Fields mirror the design-document §8.1 message contract:
 * <ul>
 *   <li>{@code type} — {@code "BID"} (normal), {@code "HIT_MAX"} (auction ends).</li>
 *   <li>{@code previousLeaderId} — the user the current bid displaced
 *       (decision 6), {@code null} for the first bid.</li>
 *   <li>{@code newEndTimeMs} — the possibly-extended end time so the client
 *       can resync its local countdown (decision 3).</li>
 * </ul>
 */
public class BidBroadcast {

    private String type;
    private Long auctionId;
    private Long bidId;
    private Long userId;
    private BigDecimal price;
    private Long previousLeaderId;
    private BigDecimal currentPrice;
    private Long newEndTimeMs;

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getBidId() {
        return bidId;
    }

    public void setBidId(Long bidId) {
        this.bidId = bidId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public Long getPreviousLeaderId() {
        return previousLeaderId;
    }

    public void setPreviousLeaderId(Long previousLeaderId) {
        this.previousLeaderId = previousLeaderId;
    }

    public BigDecimal getCurrentPrice() {
        return currentPrice;
    }

    public void setCurrentPrice(BigDecimal currentPrice) {
        this.currentPrice = currentPrice;
    }

    public Long getNewEndTimeMs() {
        return newEndTimeMs;
    }

    public void setNewEndTimeMs(Long newEndTimeMs) {
        this.newEndTimeMs = newEndTimeMs;
    }
}
