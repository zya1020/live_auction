package com.auction.auctionbackend.event;

/**
 * Application event published when an auction is cancelled (either from PENDING
 * or ACTIVE). Consumed by {@code AuctionEventListener} to release frozen wallet
 * balances and broadcast the CANCELLED notification to subscribers.
 *
 * <p>{@code reason} is the host-supplied explanation (plan Task 3.4); it is
 * logged for audit and can be forwarded to subscribers as part of the
 * CANCELLED broadcast envelope. Defaults to a generic label when the caller
 * passes {@code null} or blank.</p>
 */
public record AuctionCancelledEvent(Long auctionId, String reason) {
    public AuctionCancelledEvent {
        if (reason == null || reason.isBlank()) {
            reason = "主播取消";
        }
    }
    public AuctionCancelledEvent(Long auctionId) {
        this(auctionId, "主播取消");
    }
}
