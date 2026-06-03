package com.auction.auctionbackend;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.auction.AuctionService;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.domain.order.OrderService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.domain.wallet.WalletTransaction;
import com.auction.auctionbackend.domain.wallet.WalletTransactionRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end smoke test for the full auction lifecycle (plan Task 5.4,
 * design §13.1). Exercises the business flow in-process against the
 * running docker-compose MySQL/Redis:
 *
 * <ol>
 *   <li>Register host + buyer with pre-seeded wallets (host=10000, buyer=1000).</li>
 *   <li>Host creates auction (PENDING).</li>
 *   <li>Manually transition to ACTIVE (set DB status + Redis key).</li>
 *   <li>Buyer bids 100 (bid_record inserted, wallet frozen 100).</li>
 *   <li>Manually transition to ENDED (set status, call OrderService.createOnAuctionEnd).</li>
 *   <li>Verify order exists with PENDING.</li>
 *   <li>Call OrderService.pay(orderId, buyerId).</li>
 *   <li>Verify order = CLOSED, wallet frozen decremented to 0, balance 1000 unchanged,
 *       PAY_DEDUCT tx recorded.</li>
 * </ol>
 *
 * <p>This test bypasses the STOMP path (Task 6.4 covers the WS E2E) and the
 * auction state machine driver (we mutate auction status directly) to keep the
 * scope focused on the "DB + service layer" closed loop. It complements the
 * more granular {@code Integration_*Test} classes in the {@code domain/}
 * package by stitching those pieces together end-to-end.</p>
 *
 * <p>BidRecord is inserted via {@link JdbcTemplate} to bypass the Hibernate
 * composite-PK+IDENTITY limitation documented in {@code BidService}.</p>
 */
class E2E_AuctionLifecycleTest extends AbstractIntegrationTest {

    @Autowired UserRepository userRepository;
    @Autowired AuctionService auctionService;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired BidRepository bidRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderService orderService;
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository walletTxRepository;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTestData() {
        // FK-aware truncate so reruns against the shared auction_test DB are idempotent.
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        // Drop any leftover per-auction locks so the Redisson tryLock doesn't inherit
        // a stale lease from a prior failed run.
        for (String key : redis.keys("lock:auction:*")) {
            redis.delete(key);
        }
        // Drop any leftover per-auction hot keys (status, current_price, ranking, ...).
        for (String key : redis.keys("auction:*")) {
            redis.delete(key);
        }
    }

    @Test
    void full_lifecycle_register_create_bid_end_pay() {
        // -------------------------------------------------------------
        // 1. Register host + buyer (auto-create wallets).
        //    Host gets 10000 (never touched by this test), buyer gets 1000.
        // -------------------------------------------------------------
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        Wallet hostWallet = TestDataFactory.makeWallet(host.getId(), "10000");
        walletRepository.save(hostWallet);
        Wallet buyerWallet = TestDataFactory.makeWallet(buyer.getId(), "1000");
        walletRepository.save(buyerWallet);

        // sanity — both wallets are reachable by user id (Wallet PK is user_id, not an autoinc id)
        Wallet reloadedHostWallet = walletRepository.findById(host.getId()).orElseThrow();
        assertThat(reloadedHostWallet.getUserId()).isEqualTo(host.getId());
        Wallet reloadedBuyerWallet = walletRepository.findById(buyer.getId()).orElseThrow();
        assertThat(reloadedBuyerWallet.getBalance()).isEqualByComparingTo("1000");
        assertThat(reloadedBuyerWallet.getFrozenBalance()).isEqualByComparingTo("0");

        // -------------------------------------------------------------
        // 2. Host creates auction (PENDING).
        // -------------------------------------------------------------
        var resp = auctionService.create(host.getId(), new CreateAuctionRequest(
            "限量球鞋", null, "介绍", null,
            new BigDecimal("0"), new BigDecimal("100"), null,
            true, 30, 300, LocalDateTime.now().plusSeconds(60)
        ));
        Long auctionId = resp.id();
        assertThat(resp.status()).isEqualTo("PENDING");
        AuctionRule rule = ruleRepository.findByAuctionId(auctionId).orElseThrow();
        assertThat(rule.getAuctionId()).isEqualTo(auctionId);
        assertThat(rule.getStartPrice()).isEqualByComparingTo("0");
        assertThat(rule.getIncrement()).isEqualByComparingTo("100");

        // -------------------------------------------------------------
        // 3. Manually transition to ACTIVE (DB status + Redis hot key).
        //    Real flow uses the state machine + a scheduler; the E2E
        //    focuses on the order-creation / payment path, so we skip
        //    the time-driven START.
        // -------------------------------------------------------------
        Auction a = auctionRepository.findById(auctionId).orElseThrow();
        a.setStatus(Auction.Status.ACTIVE);
        auctionRepository.save(a);
        redis.opsForValue().set("auction:" + auctionId + ":status", "ACTIVE");
        redis.opsForValue().set(
            "auction:" + auctionId + ":end_time",
            String.valueOf(Instant.now().plusSeconds(60).toEpochMilli()));

        // -------------------------------------------------------------
        // 4. Buyer bids 100 — bid_record inserted + wallet frozen 100.
        //    We inline the orchestration here (freezing + insert) rather
        //    than calling BidService.bid() so the test stays focused on
        //    the post-bid state observable from DB. BidService is fully
        //    covered by Integration_BidServiceTest. We use jdbcTemplate
        //    for the freeze (CAS UPDATE) and the BidRecord insert to
        //    stay transaction-agnostic and mirror BidService's choice
        //    of JdbcTemplate for the BidRecord insert (composite PK +
        //    IDENTITY limitation).
        // -------------------------------------------------------------
        BigDecimal bidPrice = new BigDecimal("100");
        int frozen = jdbcTemplate.update(
            "UPDATE wallet SET balance = balance - ?, frozen_balance = frozen_balance + ?, " +
                "version = version + 1 WHERE user_id = ? AND version = ? AND balance >= ?",
            bidPrice, bidPrice, buyer.getId(), 0, bidPrice);
        assertThat(frozen).as("freeze should succeed exactly once").isEqualTo(1);

        // Record the BID_FREEZE audit transaction (mirrors WalletService.freeze).
        jdbcTemplate.update(
            "INSERT INTO wallet_transaction (user_id, type, amount) VALUES (?, ?, ?)",
            buyer.getId(), "BID_FREEZE", bidPrice);

        // Insert the BidRecord via JdbcTemplate — Hibernate 6 can't IDENTITY
        // on a composite key, so the service layer uses JdbcTemplate too.
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement(
                "INSERT INTO bid_record (auction_id, user_id, price, debounce_key) VALUES (?, ?, ?, ?)");
            ps.setLong(1, auctionId);
            ps.setLong(2, buyer.getId());
            ps.setBigDecimal(3, bidPrice);
            ps.setString(4, "e2e-" + System.nanoTime());
            return ps;
        });

        // -------------------------------------------------------------
        // 5. Verify bid_record saved + wallet frozen 100.
        // -------------------------------------------------------------
        List<?> bids = bidRepository.findByAuctionId(auctionId);
        assertThat(bids).hasSize(1);
        Wallet walletAfterBid = walletRepository.findById(buyer.getId()).orElseThrow();
        assertThat(walletAfterBid.getBalance()).isEqualByComparingTo("900");
        assertThat(walletAfterBid.getFrozenBalance()).isEqualByComparingTo("100");

        // -------------------------------------------------------------
        // 6. Manually transition to ENDED + create winning order.
        //    The real flow does this via AuctionEventListener.onEnded →
        //    OrderService.createOnAuctionEnd; we just set the status and
        //    call the same service method directly.
        // -------------------------------------------------------------
        a.setStatus(Auction.Status.ENDED);
        a.setActualEndTime(Instant.now());
        auctionRepository.save(a);
        redis.opsForValue().set("auction:" + auctionId + ":status", "ENDED");

        Order order = orderService.createOnAuctionEnd(auctionId);
        assertThat(order).as("order must be created on auction end").isNotNull();
        Long orderId = order.getId();

        // -------------------------------------------------------------
        // 7. Verify order exists with PENDING.
        // -------------------------------------------------------------
        Order loaded = orderRepository.findById(orderId).orElseThrow();
        assertThat(loaded.getAuctionId()).isEqualTo(auctionId);
        assertThat(loaded.getBuyerId()).isEqualTo(buyer.getId());
        assertThat(loaded.getFinalPrice()).isEqualByComparingTo("100");
        assertThat(loaded.getStatus()).isEqualTo(Order.Status.PENDING);
        assertThat(loaded.getPaymentMethod()).isEqualTo(Order.PaymentMethod.MOCK);

        // -------------------------------------------------------------
        // 8. Pay the order.
        //    OrderService.pay() persists status=PAID, deducts frozen
        //    balance, and publishes OrderPaidEvent. The downstream
        //    OrderEventListener chain then publishes OrderClosedEvent;
        //    OrderEventListener.onClosed drives the state machine
        //    PAID → CLOSED synchronously. The order therefore ends in
        //    CLOSED by the time pay() returns.
        // -------------------------------------------------------------
        Order paid = orderService.pay(orderId, buyer.getId());
        assertThat(paid.getStatus()).isEqualTo(Order.Status.CLOSED);

        // -------------------------------------------------------------
        // 9. Verify order = CLOSED (post-deduct), wallet frozen decremented
        //    to 0, balance 900 unchanged (deduct only touches frozen),
        //    PAY_DEDUCT tx recorded.
        // -------------------------------------------------------------
        Order afterPay = orderRepository.findById(orderId).orElseThrow();
        assertThat(afterPay.getStatus()).isEqualTo(Order.Status.CLOSED);
        assertThat(afterPay.getPaidAmount()).isEqualByComparingTo("100");
        assertThat(afterPay.getTransactionId()).startsWith("MOCK-");
        assertThat(afterPay.getPaidAt()).isNotNull();

        Wallet finalWallet = walletRepository.findById(buyer.getId()).orElseThrow();
        assertThat(finalWallet.getBalance()).isEqualByComparingTo("900");
        assertThat(finalWallet.getFrozenBalance()).isEqualByComparingTo("0");

        List<WalletTransaction> txs = walletTxRepository.findAll();
        WalletTransaction payDeduct = txs.stream()
            .filter(t -> t.getType() == WalletTransaction.Type.PAY_DEDUCT)
            .findFirst()
            .orElseThrow(() -> new AssertionError("PAY_DEDUCT tx not recorded"));
        assertThat(payDeduct.getAmount()).isEqualByComparingTo("100");
        assertThat(payDeduct.getRefOrderId()).isEqualTo(orderId);
    }
}
