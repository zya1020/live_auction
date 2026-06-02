package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.domain.order.statemachine.OrderStateMachineService;
import com.auction.auctionbackend.domain.wallet.WalletService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 1-minute sweeper that times out {@code PENDING} orders whose buyer never
 * paid inside the configured payment window (plan Task 3.3, design §8.5,
 * decision 8).
 *
 * <p><b>What this scheduler does, per timed-out order.</b>
 * <ol>
 *   <li>Drives the order state machine PENDING → TIMEOUT via
 *       {@link OrderStateMachineService#sendEvent}. This persists the new
 *       status to the DB and fires an {@code OrderTimeoutEvent} on the
 *       application event bus. The downstream
 *       {@code OrderEventListener.onTimeout} listens to that and publishes
 *       an {@code AuctionReListedEvent} (Task 1.5 wiring — unchanged here).</li>
 *   <li>Unfreezes every bid's {@code frozenBalance} for the auction, including
 *       the winning bid. The winner never paid so the full bid amount must
 *       return to their wallet; the losing bids return to their owners for
 *       the same reason.</li>
 * </ol>
 *
 * <p><b>Why a scheduler and not a per-order deadline queue.</b> The plan
 * specifies a 1-minute fixed-rate poll over
 * {@link OrderRepository#findByStatusAndCreatedAtBefore} — this is simpler
 * than a SortedSet-based delay queue, survives node restarts without state
 * migration, and is good enough at the 30-minute resolution the payment
 * window allows.
 *
 * <p><b>Failure isolation.</b> A single timed-out order that throws (state
 * machine error, wallet CAS timeout, …) is logged and skipped; the next
 * 60 s tick will retry it. The sweep must not stop on the first error.
 *
 * <p><b>TODO.</b> The follow-on {@code AuctionReListedEvent} listener is
 * expected (per plan Step 3) to clear the per-auction Redis cache
 * ({@code current_price}, {@code ranking}, {@code end_time}) and broadcast
 * the {@code RE_LISTED} STOMP notification. That wiring is owned by a later
 * task; for now, only the order state transition + bid unfreeze happen here.
 */
@Component
public class OrderPayTimeoutScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrderPayTimeoutScheduler.class);

    /** Sweep cadence: every 60 seconds. */
    static final long FIXED_RATE_MS = 60_000L;
    /** PENDING orders older than this get timed out. */
    static final long TIMEOUT_THRESHOLD_MINUTES = 30L;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderStateMachineService orderStateMachineService;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private WalletService walletService;

    /**
     * Scheduled tick. Package-private so the integration test can drive it
     * directly without waiting on the 60 s fixed-rate cadence (mirrors the
     * pattern in {@link AuctionExtendFallbackScheduler#check()}).
     */
    @Scheduled(fixedRate = FIXED_RATE_MS)
    public void check() {
        Instant threshold = Instant.now().minus(TIMEOUT_THRESHOLD_MINUTES, ChronoUnit.MINUTES);
        List<Order> pending;
        try {
            pending = orderRepository.findByStatusAndCreatedAtBefore(
                Order.Status.PENDING, threshold);
        } catch (RuntimeException dbErr) {
            log.warn("OrderRepository.findByStatusAndCreatedAtBefore failed: {}", dbErr.getMessage());
            return;
        }
        if (pending == null || pending.isEmpty()) {
            return;
        }
        int timedOut = 0;
        int failed = 0;
        for (Order o : pending) {
            try {
                timeoutOne(o);
                timedOut++;
            } catch (RuntimeException perOrderErr) {
                failed++;
                log.warn("Failed to timeout order {} (auction {}): {}",
                    o.getId(), o.getAuctionId(), perOrderErr.getMessage());
            }
        }
        if (log.isDebugEnabled() || timedOut > 0 || failed > 0) {
            log.info("OrderPayTimeoutScheduler tick: threshold={} pending={} timedOut={} failed={}",
                threshold, pending.size(), timedOut, failed);
        }
    }

    /**
     * Drives a single order to TIMEOUT and unfreezes its bids. Split out so
     * the per-order failure path in {@link #check()} can catch exceptions
     * without aborting the sweep.
     */
    private void timeoutOne(Order o) {
        // 1. Drive the state machine PENDING → TIMEOUT. The state change
        //    listener persists the new status, fires OrderTimeoutEvent, and
        //    OrderEventListener.onTimeout then publishes AuctionReListedEvent
        //    (Task 1.5 / 3.3 wiring).
        orderStateMachineService.sendEvent(o.getId(), Order.Event.TIMEOUT);

        // 2. Unfreeze every bid's frozenBalance. walletService.unfreezeAll
        //    runs each unfreeze in its own short transaction so a single
        //    CAS miss does not poison the whole batch.
        List<BidRecord> bids = bidRepository.findByAuctionId(o.getAuctionId());
        walletService.unfreezeAll(o.getAuctionId(), bids);

        log.info("order {} (auction {}) timed out — {} bids unfrozen, AuctionReListedEvent published",
            o.getId(), o.getAuctionId(), bids.size());
    }
}
