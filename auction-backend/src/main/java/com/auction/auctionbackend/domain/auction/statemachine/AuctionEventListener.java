package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.wallet.WalletService;
import com.auction.auctionbackend.event.AuctionCancelledEvent;
import com.auction.auctionbackend.event.AuctionEndedEvent;
import com.auction.auctionbackend.event.AuctionReListedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Side-effect handler for the domain events published by
 * {@link AuctionStateChangeListener} when the auction state machine advances.
 *
 * <p>Responsibilities split across the three events:
 * <ul>
 *   <li>{@link AuctionEndedEvent} — in a future task (1.6) we will create a
 *       winning order and broadcast a "finished" message over STOMP. For now
 *       we just log; the bidding path already has all the data needed.</li>
 *   <li>{@link AuctionCancelledEvent} — release every bidder's frozen balance
 *       and (later) broadcast a CANCELLED message.</li>
 *   <li>{@link AuctionReListedEvent} — log; in a future task we will clear
 *       any per-auction Redis keys and broadcast a RE_LISTED message.</li>
 * </ul>
 *
 * <p>This class is intentionally thin and idempotent: re-delivery of the same
 * domain event is fine because each handler is a single short transaction
 * and {@link WalletService#unfreeze} is itself CAS-guarded.</p>
 */
@Component
public class AuctionEventListener {

    private static final Logger log = LoggerFactory.getLogger(AuctionEventListener.class);

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private WalletService walletService;

    /**
     * Fired after an auction transitions to ENDED. Future task: create the
     * winning order and broadcast a finished message over STOMP. For now we
     * just log.
     */
    @EventListener
    public void onEnded(AuctionEndedEvent event) {
        log.info("auction {} ENDED — winning-order creation is wired in Task 1.6",
            event.auctionId());
    }

    /**
     * Fired after an auction is cancelled (from PENDING or ACTIVE). Unfreeze
     * every existing bid so bidders get their money back immediately.
     */
    @EventListener
    @Transactional
    public void onCancelled(AuctionCancelledEvent event) {
        log.info("auction {} CANCELLED (reason='{}') — releasing frozen balances",
            event.auctionId(), event.reason());
        List<BidRecord> bids = bidRepository.findByAuctionId(event.auctionId());
        for (BidRecord b : bids) {
            try {
                walletService.unfreeze(b.getUserId(), b.getPrice(), b.getId());
            } catch (RuntimeException ex) {
                // Don't let one bad CAS poison the rest of the batch.
                log.warn("unfreeze failed for bid {} user {} amount {}: {}",
                    b.getId(), b.getUserId(), b.getPrice(), ex.getMessage());
            }
        }
    }

    /**
     * Fired after an auction is re-listed (ENDED → PENDING). Future task: clear
     * Redis keys and broadcast RE_LISTED.
     */
    @EventListener
    public void onReListed(AuctionReListedEvent event) {
        log.info("auction {} RE_LISTED — Redis cleanup is wired in a later task",
            event.auctionId());
    }
}
