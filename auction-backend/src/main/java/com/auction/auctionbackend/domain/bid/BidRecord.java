package com.auction.auctionbackend.domain.bid;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "bid_record", uniqueConstraints = {
    @UniqueConstraint(name = "uk_bid_debounce",
        columnNames = {"auction_id", "user_id", "debounce_key", "created_at"})
})
@IdClass(BidRecordId.class)
public class BidRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Id
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "auction_id", nullable = false) private Long auctionId;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal price;
    @Column(name = "debounce_key", nullable = false, length = 64) private String debounceKey;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getAuctionId() { return auctionId; }
    public void setAuctionId(Long auctionId) { this.auctionId = auctionId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public String getDebounceKey() { return debounceKey; }
    public void setDebounceKey(String debounceKey) { this.debounceKey = debounceKey; }
}
