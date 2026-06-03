package com.auction.auctionbackend.domain.auction.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

public record CreateAuctionRequest(
    @NotBlank @Size(max = 200) String title,
    @Size(max = 500) String coverUrl,
    String description,
    @Size(max = 500) String liveStreamUrl,
    @NotNull @DecimalMin("0") BigDecimal startPrice,
    @NotNull @DecimalMin("0.01") @DecimalMax("10000") BigDecimal increment,
    @DecimalMin("0.01") BigDecimal maxPrice,
    Boolean autoExtend,
    @Min(10) @Max(60) Integer extendSeconds,
    @Min(60) @Max(86400) Integer durationSeconds,
    @NotNull LocalDateTime startTime
) {}
