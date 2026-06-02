package com.auction.auctionbackend.event;

/**
 * Application event published when an auction transitions into the ENDED state
 * (i.e. it finished successfully because at least one bid was placed).
 *
 * <p>Consumed by {@code AuctionEventListener} to (1) create the winning order and
 * (2) broadcast a finished message to the STOMP topic.</p>
 */
public record AuctionEndedEvent(Long auctionId) {}
