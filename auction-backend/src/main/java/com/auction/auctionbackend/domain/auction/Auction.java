package com.auction.auctionbackend.domain.auction;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "auction")
public class Auction {
    public enum Status { PENDING, ACTIVE, ENDED, UNSOLD, CANCELLED }

    /**
     * Events that can be sent to the auction state machine. The transitions and
     * which events are legal in each state are configured in
     * {@code AuctionStateMachineConfig}.
     */
    public enum Event { START, BID, EXTEND, END, HIT_MAX, CANCEL, RE_LIST }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "seller_id", nullable = false) private Long sellerId;
    @Column(nullable = false, length = 200) private String title;
    @Column(name = "cover_url", length = 500) private String coverUrl;
    @Column(columnDefinition = "TEXT") private String description;
    @Column(name = "live_stream_url", length = 500) private String liveStreamUrl;

    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "start_time", nullable = false) private Instant startTime;
    @Column(name = "end_time", nullable = false) private Instant endTime;
    @Column(name = "actual_end_time") private Instant actualEndTime;
    @Column(name = "relist_count", nullable = false) private Integer relistCount = 0;
    @Column(name = "current_end_time_ms") private Long currentEndTimeMs;

    @Column(name = "created_at", insertable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", insertable = false, updatable = false) private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getSellerId() { return sellerId; }
    public void setSellerId(Long sellerId) { this.sellerId = sellerId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getCoverUrl() { return coverUrl; }
    public void setCoverUrl(String coverUrl) { this.coverUrl = coverUrl; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getLiveStreamUrl() { return liveStreamUrl; }
    public void setLiveStreamUrl(String liveStreamUrl) { this.liveStreamUrl = liveStreamUrl; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getStartTime() { return startTime; }
    public void setStartTime(Instant startTime) { this.startTime = startTime; }
    public Instant getEndTime() { return endTime; }
    public void setEndTime(Instant endTime) { this.endTime = endTime; }
    public Instant getActualEndTime() { return actualEndTime; }
    public void setActualEndTime(Instant actualEndTime) { this.actualEndTime = actualEndTime; }
    public Integer getRelistCount() { return relistCount; }
    public void setRelistCount(Integer relistCount) { this.relistCount = relistCount; }
    public Long getCurrentEndTimeMs() { return currentEndTimeMs; }
    public void setCurrentEndTimeMs(Long currentEndTimeMs) { this.currentEndTimeMs = currentEndTimeMs; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
