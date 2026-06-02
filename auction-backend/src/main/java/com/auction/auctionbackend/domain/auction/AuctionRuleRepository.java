package com.auction.auctionbackend.domain.auction;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface AuctionRuleRepository extends JpaRepository<AuctionRule, Long> {
    Optional<AuctionRule> findByAuctionId(Long auctionId);
}
