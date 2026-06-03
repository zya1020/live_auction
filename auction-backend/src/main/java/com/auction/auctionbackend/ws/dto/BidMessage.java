package com.auction.auctionbackend.ws.dto;

import java.math.BigDecimal;

/**
 * Inbound STOMP frame for {@code /app/auction/{auctionId}/bid} (plan Task 2.3).
 *
 * <p>Only carries the bidder's offer — the {@code userId} comes from the
 * authenticated STOMP session via {@code UserIdChannelInterceptor}, never from
 * the payload (§7.1, §8.1).
 *
 * @param price the offered price in CNY (must be strictly greater than the
 *              current price; higher than {@code startPrice} for the first bid)
 */
public class BidMessage {

    private BigDecimal price;

    public BidMessage() {
    }

    public BidMessage(BigDecimal price) {
        this.price = price;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }
}
