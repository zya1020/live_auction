package com.auction.auctionbackend.domain.auction;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "auction_rule")
public class AuctionRule {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "auction_id", nullable = false, unique = true) private Long auctionId;
    @Column(name = "start_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal startPrice = BigDecimal.ZERO;

    // 注意：`increment` 是 MySQL 保留字，列名用反引号
    @Column(name = "`increment`", nullable = false, precision = 12, scale = 2)
    private BigDecimal increment;

    @Column(name = "max_price", precision = 12, scale = 2) private BigDecimal maxPrice;

    @Column(name = "auto_extend", nullable = false) private Boolean autoExtend = true;
    @Column(name = "extend_seconds", nullable = false) private Integer extendSeconds = 30;
    @Column(name = "duration_seconds", nullable = false) private Integer durationSeconds = 300;
    @Column(name = "pay_timeout_seconds", nullable = false) private Integer payTimeoutSeconds = 1800;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAuctionId() { return auctionId; }
    public void setAuctionId(Long auctionId) { this.auctionId = auctionId; }
    public BigDecimal getStartPrice() { return startPrice; }
    public void setStartPrice(BigDecimal startPrice) { this.startPrice = startPrice; }
    public BigDecimal getIncrement() { return increment; }
    public void setIncrement(BigDecimal increment) { this.increment = increment; }
    public BigDecimal getMaxPrice() { return maxPrice; }
    public void setMaxPrice(BigDecimal maxPrice) { this.maxPrice = maxPrice; }
    public Boolean getAutoExtend() { return autoExtend; }
    public void setAutoExtend(Boolean autoExtend) { this.autoExtend = autoExtend; }
    public Integer getExtendSeconds() { return extendSeconds; }
    public void setExtendSeconds(Integer extendSeconds) { this.extendSeconds = extendSeconds; }
    public Integer getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Integer durationSeconds) { this.durationSeconds = durationSeconds; }
    public Integer getPayTimeoutSeconds() { return payTimeoutSeconds; }
    public void setPayTimeoutSeconds(Integer payTimeoutSeconds) { this.payTimeoutSeconds = payTimeoutSeconds; }
}
