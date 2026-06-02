package com.auction.auctionbackend.domain.wallet;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "wallet_transaction")
public class WalletTransaction {
    public enum Type { BID_FREEZE, BID_UNFREEZE, PAY_DEDUCT, PAY_REFUND, CANCEL_UNFREEZE }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false) private Long userId;

    @Enumerated(EnumType.STRING) @Column(nullable = false) private Type type;

    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal amount;

    @Column(name = "ref_bid_id") private Long refBidId;
    @Column(name = "ref_order_id") private Long refOrderId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Type getType() { return type; }
    public void setType(Type type) { this.type = type; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public Long getRefBidId() { return refBidId; }
    public void setRefBidId(Long refBidId) { this.refBidId = refBidId; }
    public Long getRefOrderId() { return refOrderId; }
    public void setRefOrderId(Long refOrderId) { this.refOrderId = refOrderId; }
    public Instant getCreatedAt() { return createdAt; }
}
