package com.auction.auctionbackend.event;

/**
 * Application event published when an order times out (PENDING → TIMEOUT,
 * i.e. the buyer never paid within the payment window). Consumed by
 * {@code OrderEventListener} which publishes an {@code AuctionReListedEvent}
 * so the underlying auction can be re-listed.
 */
public record OrderTimeoutEvent(Long orderId, Long auctionId) {}
