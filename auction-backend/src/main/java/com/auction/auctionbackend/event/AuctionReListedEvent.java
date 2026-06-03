package com.auction.auctionbackend.event;

/**
 * Application event published when an auction is re-listed (ENDED → PENDING),
 * for example after a winning order times out without payment. Consumed by
 * {@code AuctionEventListener} to clear any Redis keys and broadcast the
 * RE_LISTED notification.
 */
public record AuctionReListedEvent(Long auctionId) {}
