package com.auction.auctionbackend.domain.bid;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * Composite key for BidRecord. The underlying table is partitioned by created_at,
 * so MySQL 8.0 requires created_at to be part of every unique key (including the
 * primary key). This class is referenced by {@link BidRecord} via @IdClass.
 */
public class BidRecordId implements Serializable {

    private Long id;
    private Instant createdAt;

    public BidRecordId() {
    }

    public BidRecordId(Long id, Instant createdAt) {
        this.id = id;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BidRecordId that)) return false;
        return Objects.equals(id, that.id) && Objects.equals(createdAt, that.createdAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, createdAt);
    }
}
