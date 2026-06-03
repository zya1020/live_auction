package com.auction.auctionbackend.domain.order;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "order_tbl")
public class Order {
    public enum Status { PENDING, PAID, CLOSED, REFUNDED, TIMEOUT }
    public enum PaymentMethod { MOCK, WECHAT, ALIPAY }

    /**
     * Events that can be sent to the order state machine. The transitions and
     * which events are legal in each state are configured in
     * {@code OrderStateMachineConfig}.
     */
    public enum Event { PAY, CLOSE, TIMEOUT }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "auction_id", nullable = false, unique = true) private Long auctionId;
    @Column(name = "buyer_id", nullable = false) private Long buyerId;
    @Column(name = "final_price", nullable = false, precision = 12, scale = 2) private BigDecimal finalPrice;

    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "paid_amount", precision = 12, scale = 2) private BigDecimal paidAmount;
    @Enumerated(EnumType.STRING) @Column(name = "payment_method", nullable = false)
    private PaymentMethod paymentMethod = PaymentMethod.MOCK;
    @Column(name = "transaction_id", length = 64) private String transactionId;
    @Column(name = "paid_at") private Instant paidAt;

    @Column(name = "created_at", insertable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", insertable = false, updatable = false) private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAuctionId() { return auctionId; }
    public void setAuctionId(Long auctionId) { this.auctionId = auctionId; }
    public Long getBuyerId() { return buyerId; }
    public void setBuyerId(Long buyerId) { this.buyerId = buyerId; }
    public BigDecimal getFinalPrice() { return finalPrice; }
    public void setFinalPrice(BigDecimal finalPrice) { this.finalPrice = finalPrice; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public BigDecimal getPaidAmount() { return paidAmount; }
    public void setPaidAmount(BigDecimal paidAmount) { this.paidAmount = paidAmount; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(PaymentMethod paymentMethod) { this.paymentMethod = paymentMethod; }
    public String getTransactionId() { return transactionId; }
    public void setTransactionId(String transactionId) { this.transactionId = transactionId; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
