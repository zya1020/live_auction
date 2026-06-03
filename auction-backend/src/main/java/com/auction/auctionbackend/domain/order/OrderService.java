package com.auction.auctionbackend.domain.order;

import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.wallet.WalletService;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.event.OrderPaidEvent;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Order-creation orchestration (plan Task 3.1, design §8.3).
 *
 * <p>Single entry point is {@link #createOnAuctionEnd(Long)}: when an auction
 * transitions to {@code ENDED} the {@code AuctionEventListener} hands the
 * auction id here, and this method materializes the winning order
 * (decision 10 tiebreaker, decision H6 dedup).
 *
 * <p>Dedup strategy — three layers, all must fail for a duplicate order to
 * slip through (which is the design intent, not a defect):
 * <ol>
 *   <li>Redisson distributed lock keyed on the auction id serialises
 *       per-auction order creation across all application nodes.</li>
 *   <li>Double-check via {@link OrderRepository#findByAuctionId} — fast path
 *       for the common "auction ended once, second listener is a re-delivery"
 *       case.</li>
 *   <li>UNIQUE INDEX {@code uk_order_auction} on {@code order_tbl.auction_id}
 *       is the database-level safety net. If two threads slip past (1) and
 *       (2) at exactly the same instant — for example if the lock lease
 *       expires mid-flight — both try to INSERT, the second hits a
 *       {@link DataIntegrityViolationException}, and we recover by
 *       re-reading the row.</li>
 * </ol>
 *
 * <p>Lock ordering: the Redisson lock is acquired BEFORE the JPA transaction
 * opens, so the transaction runs entirely under the lock. We use
 * {@code tryLock(0, 5_000, MILLISECONDS)} — a zero-wait acquisition attempt
 * followed by up to 5s of lease-backed wait — so concurrent callers on the
 * same node serialise quickly without spinning the CPU.
 *
 * <p>If the auction had no bids we return {@code null} (流拍). Callers should
 * publish an {@code UNSOLD}-style event in that case — not the concern of
 * this service.
 *
 * <p>Note (Task 3.1 scope): we do NOT call {@code walletService.unfreeze}
 * for the losing bids here. That path is owned by
 * {@code AuctionEventListener.onCancelled} (Task 3.4) and runs in its own
 * short transaction. Doing it here would require refetching every bid
 * and serialising 50+ CAS loops inside a single transaction — that's a
 * separate, larger refactor.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    /** Lock-key prefix; the auction id is appended. */
    private static final String LOCK_PREFIX = "lock:auction:";
    private static final String LOCK_SUFFIX = ":create_order";

    /** How long a stalled caller waits for the create-order lock. */
    private static final long LOCK_WAIT_MS = 5_000L;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private RedissonClient redisson;

    @Autowired
    private WalletService walletService;

    @Autowired
    private ApplicationEventPublisher publisher;

    /**
     * Self-injection (via {@code @Lazy} to avoid the circular-bean error) so
     * {@link #createOrderInTransaction(Long)} runs through Spring's
     * {@code @Transactional} proxy. A direct {@code this.method()} call would
     * bypass the proxy and silently skip the transaction.
     */
    @Autowired
    @Lazy
    private OrderService self;

    /**
     * Create the winning {@link Order} for a just-ended auction, or return
     * the existing one if the auction has already been processed.
     *
     * <p>Returns {@code null} if the auction ended without any bids.
     *
     * @throws BusinessException {@link ErrorCode#LOCK_TIMEOUT} if the
     *         create-order lock could not be acquired within the wait window.
     */
    public Order createOnAuctionEnd(Long auctionId) {
        RLock lock = redisson.getLock(LOCK_PREFIX + auctionId + LOCK_SUFFIX);
        boolean locked = false;
        try {
            locked = lock.tryLock(0, LOCK_WAIT_MS, TimeUnit.MILLISECONDS);
            if (!locked) {
                throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
            }
            // Run the DB work through the proxy so @Transactional applies.
            return self.createOrderInTransaction(auctionId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    /**
     * Transactional body of order creation. Lives in its own method (and is
     * called via the self-injected proxy {@code self}) so Spring AOP can
     * apply the {@code @Transactional} advice.
     *
     * <p>Why {@code REQUIRES_NEW} instead of {@code REQUIRED}: the lock is
     * held in the outer (non-transactional) method and released AFTER this
     * method returns. {@code REQUIRES_NEW} guarantees the inner commit
     * happens before the lock is released, so any subsequent caller that
     * grabs the lock will see the new order row in their
     * {@code findByAuctionId} double-check.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Order createOrderInTransaction(Long auctionId) {
        // Layer 2: double-check after the lock — the cheap, expected case
        // for a re-delivered AuctionEndedEvent.
        Optional<Order> existing = orderRepository.findByAuctionId(auctionId);
        if (existing.isPresent()) {
            log.info("auction {} already has order {} — skipping create", auctionId, existing.get().getId());
            return existing.get();
        }

        // Find the winning bid (decision 10: highest price, ties broken by
        // earliest createdAt — the repository method encodes the order).
        Optional<BidRecord> winner = bidRepository.findFirstByAuctionIdOrderByPriceDescCreatedAtAsc(auctionId);
        if (winner.isEmpty()) {
            log.info("auction {} ended with no bids — 流拍, no order created", auctionId);
            return null;
        }
        BidRecord winningBid = winner.get();

        // Materialize the order. PENDING is the initial state — payment
        // (Task 3.2) walks PENDING → PAID → CLOSED.
        Order o = new Order();
        o.setAuctionId(auctionId);
        o.setBuyerId(winningBid.getUserId());
        o.setFinalPrice(winningBid.getPrice());
        o.setStatus(Order.Status.PENDING);
        o.setPaymentMethod(Order.PaymentMethod.MOCK);

        try {
            return orderRepository.save(o);
        } catch (DataIntegrityViolationException dup) {
            // Layer 3 (DB-level safety net): two callers both passed the
            // double-check, both tried to INSERT, MySQL rejected the second
            // on uk_order_auction. The row exists, re-read it.
            log.info("auction {} duplicate-insert race lost to UNIQUE constraint — re-reading winner", auctionId);
            return orderRepository.findByAuctionId(auctionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL,
                    "UNIQUE violation on order_tbl.auction_id=" + auctionId
                        + " but findByAuctionId returned empty"));
        }
    }

    /**
     * Pay the buyer's winning order (plan Task 3.2, design §8.4).
     *
     * <p>Flow:
     * <ol>
     *   <li>Load the order; verify the caller is the buyer (else {@code FORBIDDEN}).</li>
     *   <li>Verify the order is still {@code PENDING} (else {@code AUCTION_ENDED},
     *       reusing the existing "auction flow has already advanced" code).</li>
     *   <li>Deduct the final price from the buyer's wallet — this is a CAS
     *       operation against {@code wallet.frozenBalance}, so a racing
     *       concurrent pay attempt is detected and either retried or
     *       surfaced as {@code LOCK_TIMEOUT}.</li>
     *   <li>Persist the paid state on the order row (status, paidAmount,
     *       paidAt, transactionId).</li>
     *   <li>Publish an {@link OrderPaidEvent}. {@code OrderEventListener} is
     *       already wired to consume this and forward an {@code OrderClosedEvent}
     *       (and, in a future task, to drive the state machine to CLOSED).</li>
     * </ol>
     *
     * <p>The state-machine transition itself is not driven here — keeping the
     * wallet deduction, the order row update, and the event publication
     * inside one {@code @Transactional} boundary, and letting
     * {@code OrderEventListener} chain the PAID → CLOSED transition
     * asynchronously, is simpler and matches the design's separation of
     * "money movement" from "lifecycle signal".</p>
     *
     * @throws BusinessException {@link ErrorCode#ORDER_NOT_FOUND},
     *         {@link ErrorCode#FORBIDDEN}, or {@link ErrorCode#AUCTION_ENDED}.
     */
    @Transactional
    public Order pay(Long orderId, Long userId) {
        Order o = orderRepository.findById(orderId)
            .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
        if (!o.getBuyerId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (o.getStatus() != Order.Status.PENDING) {
            // Any non-PENDING state means the order has already been paid,
            // closed, timed out, or refunded. The plan specifies AUCTION_ENDED
            // as the closest-fitting 4xxxx code in the catalog.
            throw new BusinessException(ErrorCode.AUCTION_ENDED);
        }

        // CAS deduction of the buyer's frozen balance. If the wallet row
        // can't be brought to a state where frozenBalance >= finalPrice
        // after 3 retries (extremely unlikely for a single user paying a
        // single order, but possible under contention), the throw surfaces
        // as a 504 LOCK_TIMEOUT to the caller.
        walletService.deduct(o.getBuyerId(), o.getFinalPrice(), orderId);

        o.setStatus(Order.Status.PAID);
        o.setPaidAmount(o.getFinalPrice());
        o.setPaidAt(Instant.now());
        o.setTransactionId("MOCK-" + UUID.randomUUID());
        Order paid = orderRepository.save(o);

        // Publish the PAID event; the listener chain will eventually drive
        // the order to CLOSED. We do NOT call OrderStateMachineService
        // directly here — that would race with the listener's own
        // state-change handler.
        publisher.publishEvent(new OrderPaidEvent(paid.getId(), paid.getBuyerId(), paid.getPaidAmount()));

        log.info("order {} paid by buyer {} amount {} txId {}",
            paid.getId(), paid.getBuyerId(), paid.getPaidAmount(), paid.getTransactionId());
        return paid;
    }
}
