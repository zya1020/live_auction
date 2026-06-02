package com.auction.auctionbackend.domain.order.dto;

import com.auction.auctionbackend.domain.order.Order;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Public projection of {@link Order} returned by the order REST API.
 *
 * <p>Contains only fields safe to expose to the order owner (the buyer):
 * server-managed timestamps ({@code createdAt}, {@code updatedAt}) and
 * internal-only columns are intentionally omitted. {@code paidAmount} and
 * {@code transactionId} are only meaningful when the order is no longer
 * PENDING — they are populated by {@code OrderService.pay()}.</p>
 *
 * <p>This is a {@code record} so {@code @Valid} response bodies are immutable
 * and JSON serialization is automatic (Jackson handles Java 16+ records
 * out of the box on Spring Boot 3.x).</p>
 */
public record OrderResponse(
    Long id,
    Long auctionId,
    Long buyerId,
    BigDecimal finalPrice,
    String status,
    BigDecimal paidAmount,
    String transactionId,
    Instant paidAt
) {
    public static OrderResponse from(Order o) {
        return new OrderResponse(
            o.getId(),
            o.getAuctionId(),
            o.getBuyerId(),
            o.getFinalPrice(),
            o.getStatus().name(),
            o.getPaidAmount(),
            o.getTransactionId(),
            o.getPaidAt()
        );
    }
}
