package com.auction.auctionbackend.domain.auction.dto;

import lombok.Builder;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Builder
public record ModifyAuctionRequest(
    String title,
    String coverUrl,
    String description,
    BigDecimal maxPrice,
    LocalDateTime startTime
) {}
