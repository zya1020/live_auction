package com.auction.auctionbackend.event;

import java.math.BigDecimal;

/**
 * Application event published when an order transitions into the PAID state
 * (i.e. the buyer has successfully paid the winning price). Consumed by
 * {@code OrderEventListener} which fires the post-payment side effects
 * (broadcasting the paid notification and creating the close path).
 */
public record OrderPaidEvent(Long orderId, Long buyerId, BigDecimal amount) {}
