package com.auction.auctionbackend.domain.bid;

import java.math.BigDecimal;

/**
 * Result envelope returned from {@link BidService#bid(Long, Long, BigDecimal)}.
 * Carries the persisted {@link BidRecord} and the broadcast payload (or just
 * the final price when the bid hit {@code max_price}).
 */
public class BidResult {

    private final boolean hitMax;
    private final BidRecord bid;
    private final BidBroadcast broadcast;
    private final BigDecimal finalPrice;

    private BidResult(boolean hitMax, BidRecord bid, BidBroadcast broadcast, BigDecimal finalPrice) {
        this.hitMax = hitMax;
        this.bid = bid;
        this.broadcast = broadcast;
        this.finalPrice = finalPrice;
    }

    public static BidResult success(BidRecord bid, BidBroadcast broadcast) {
        return new BidResult(false, bid, broadcast, bid.getPrice());
    }

    public static BidResult hitMax(BigDecimal finalPrice) {
        return new BidResult(true, null, null, finalPrice);
    }

    public boolean isHitMax() {
        return hitMax;
    }

    public BidRecord getBid() {
        return bid;
    }

    public BidBroadcast getBroadcast() {
        return broadcast;
    }

    public BigDecimal getFinalPrice() {
        return finalPrice;
    }
}
