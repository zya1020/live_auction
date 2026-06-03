package com.auction.auctionbackend.event;

/**
 * Application event published when an order transitions into the CLOSED state
 * (i.e. the order has been fulfilled and closed out, typically right after
 * payment). Consumed by {@code OrderEventListener} to broadcast the
 * CLOSED notification and trigger downstream fulfilment.
 */
public record OrderClosedEvent(Long orderId) {}
