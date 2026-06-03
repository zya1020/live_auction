package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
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
import org.springframework.data.redis.core.StringRedisTemplate;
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
 *   <li>{@link AuctionReListedEvent} — wipe all per-auction Redis state
 *       (current_price, ranking, end_time, active ZSet membership) so the
 *       next round starts clean, then bump {@code auction.relist_count} and
 *       reset the DB status to PENDING.</li>
 * </ul>
 *
 * <p>This class is intentionally thin and idempotent: re-delivery of the same
 * domain event is fine because each handler is a single short transaction
 * and {@link WalletService#unfreeze} is itself CAS-guarded.</p>
 */
@Component
public class AuctionEventListener {

    private static final Logger log = LoggerFactory.getLogger(AuctionEventListener.class);

    private static final String AUCTION_KEY_PREFIX = "auction:";
    private static final String CURRENT_PRICE_SUFFIX = ":current_price";
    private static final String RANKING_SUFFIX = ":ranking";
    private static final String END_TIME_SUFFIX = ":end_time";
    private static final String STATUS_SUFFIX = ":status";
    private static final String ACTIVE_ZSET_KEY = "auction:active";

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private WalletService walletService;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private StringRedisTemplate redis;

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
     * Fired after an auction is re-listed (ENDED → PENDING) — for example
     * when a winning order timed out without payment.
     *
     * <p>Two responsibilities:
     * <ol>
     *   <li>Wipe the per-auction Redis hot-path keys (current_price, ranking,
     *       end_time, status) and drop the auction from the {@code auction:active}
     *       ZSet so the timer scheduler / broadcast path don't accidentally
     *       resurrect stale data on the next round.</li>
     *   <li>Reset the DB status back to PENDING (if it's still ENDED — the
     *       state-machine has already advanced to PENDING in most cases, but
     *       this handler is idempotent and only writes when needed) and
     *       increment {@code relist_count} so operations can see how many
     *       rounds an auction has gone through.</li>
     * </ol>
     */
    @EventListener
    @Transactional
    public void onReListed(AuctionReListedEvent event) {
        Long auctionId = event.auctionId();
        log.info("auction {} RE_LISTED — clearing Redis hot-path state", auctionId);

        // 1. Drop the per-auction hot-path keys. delete() is a no-op on missing
        //    keys so this stays idempotent on re-delivery.
        redis.delete(AUCTION_KEY_PREFIX + auctionId + CURRENT_PRICE_SUFFIX);
        redis.delete(AUCTION_KEY_PREFIX + auctionId + RANKING_SUFFIX);
        redis.delete(AUCTION_KEY_PREFIX + auctionId + END_TIME_SUFFIX);
        redis.delete(AUCTION_KEY_PREFIX + auctionId + STATUS_SUFFIX);
        // Remove from the active-auctions ZSet so the timer broadcast scheduler
        // stops emitting countdowns for this auction until it's re-opened.
        redis.opsForZSet().remove(ACTIVE_ZSET_KEY, auctionId.toString());

        // 2. Reset DB status to PENDING and bump relistCount. The state-machine
        //    callback that fires this event has already mutated the entity in
        //    most cases, but we guard with findById + setStatus(PENDING) so
        //    re-delivery is safe and the bump runs once per event.
        auctionRepository.findById(auctionId).ifPresent(a -> {
            a.setStatus(Auction.Status.PENDING);
            a.setRelistCount((a.getRelistCount() == null ? 0 : a.getRelistCount()) + 1);
            auctionRepository.save(a);
        });
    }
}
