package com.auction.auctionbackend.domain.auction.dto;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

public record AuctionResponse(
    Long id,
    Long sellerId,
    String title,
    String coverUrl,
    String description,
    String liveStreamUrl,
    String status,
    LocalDateTime startTime,
    LocalDateTime endTime,
    Integer relistCount,
    BigDecimal startPrice,
    BigDecimal increment,
    BigDecimal maxPrice,
    Boolean autoExtend,
    Integer extendSeconds
) {
    public static AuctionResponse from(Auction a, AuctionRule r) {
        return new AuctionResponse(
            a.getId(), a.getSellerId(), a.getTitle(), a.getCoverUrl(), a.getDescription(),
            a.getLiveStreamUrl(), a.getStatus().name(),
            LocalDateTime.ofInstant(a.getStartTime(), ZoneOffset.UTC),
            LocalDateTime.ofInstant(a.getEndTime(), ZoneOffset.UTC),
            a.getRelistCount(),
            r == null ? null : r.getStartPrice(),
            r == null ? null : r.getIncrement(),
            r == null ? null : r.getMaxPrice(),
            r == null ? null : r.getAutoExtend(),
            r == null ? null : r.getExtendSeconds()
        );
    }
}
