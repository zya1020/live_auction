package com.auction.auctionbackend.event;

/**
 * Application event published when an auction is cancelled (either from PENDING
 * or ACTIVE). Consumed by {@code AuctionEventListener} to release frozen wallet
 * balances and broadcast the CANCELLED notification to subscribers.
 */
public record AuctionCancelledEvent(Long auctionId) {}
