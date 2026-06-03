package com.auction.auctionbackend.domain.bid;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface BidRepository extends JpaRepository<BidRecord, BidRecordId> {

    @Query("SELECT b FROM BidRecord b WHERE b.auctionId = :auctionId " +
           "ORDER BY b.price DESC, b.createdAt ASC")
    List<BidRecord> findRanking(@Param("auctionId") Long auctionId);

    /**
     * Returns the highest-priced bid for the auction (ties broken by earliest createdAt).
     * Implemented as a derived query because standard JPQL does not support LIMIT.
     */
    Optional<BidRecord> findFirstByAuctionIdOrderByPriceDescCreatedAtAsc(Long auctionId);

    List<BidRecord> findByAuctionId(Long auctionId);

    boolean existsByAuctionId(Long auctionId);

    boolean existsByAuctionIdAndUserIdAndDebounceKey(Long auctionId, Long userId, String debounceKey);
}
