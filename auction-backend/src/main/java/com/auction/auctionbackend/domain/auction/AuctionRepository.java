package com.auction.auctionbackend.domain.auction;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;

public interface AuctionRepository extends JpaRepository<Auction, Long> {

    @Query("SELECT a FROM Auction a WHERE a.status = 'PENDING' AND a.startTime <= :now")
    List<Auction> findAuctionsToStart(@Param("now") Instant now);

    @Query("SELECT a FROM Auction a WHERE a.status = 'ACTIVE'")
    List<Auction> findActiveAuctions();
}
