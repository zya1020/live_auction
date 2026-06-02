package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.domain.wallet.WalletTransaction;
import com.auction.auctionbackend.domain.wallet.WalletTransactionRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.RelistEventRecorder;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@link OrderPayTimeoutScheduler} (plan Task 3.3,
 * design §8.5, decision 8). Boosts the full Spring context against the
 * running docker-compose MySQL/Redis, seeds a {@code PENDING} order whose
 * {@code created_at} is backdated past the 30-minute payment window, and
 * verifies the scheduler:
 * <ul>
 *   <li>transitions the order to {@code TIMEOUT} via the order state machine,</li>
 *   <li>unfreezes every bid's {@code frozenBalance} for the auction, and</li>
 *   <li>chains an {@code AuctionReListedEvent} for the underlying auction
 *       (via {@code OrderStateChangeListener} → {@code OrderEventListener}).</li>
 * </ul>
 *
 * <p>The test does <em>not</em> let Spring's {@code @Scheduled} fire the
 * {@code check()} method — it calls the package-private entry point
 * directly, so the assertions run deterministically inside the test method
 * without waiting on the 60 s fixed-rate cadence.
 */
class Integration_OrderPayTimeoutSchedulerTest extends AbstractIntegrationTest {

    @Autowired OrderPayTimeoutScheduler scheduler;
    @Autowired OrderRepository orderRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired UserRepository userRepository;
    @Autowired BidRepository bidRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository walletTxRepository;
    @Autowired RelistEventRecorder relistEventRecorder;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTestData() {
        // FK-aware truncate; same shape as Integration_PayOrderTest.
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule",
                "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        relistEventRecorder.clear();
    }

    @Test
    void times_out_old_pending_order_unfreezes_bids_and_publishes_relist() {
        // Arrange: seller + ENDED auction (the order's FK to auction must
        // resolve), bidder with a frozen bid amount, a winning bid row, and
        // a PENDING order whose created_at is backdated 31 minutes.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = TestDataFactory.makeWallet(bidder.getId(), "0");
        // Pre-freeze 50 to mimic the bid-time wallet state.
        w.setFrozenBalance(new BigDecimal("50.00"));
        walletRepository.save(w);

        // A bid for 50 — the row we expect the scheduler to unfreeze.
        // The BidRecord entity has a composite PK (id, created_at) with
        // `id` as IDENTITY and `created_at` as a DB-managed default; Hibernate
        // refuses to INSERT a composite id via IDENTITY generation, so we
        // mirror BidService and INSERT through JdbcTemplate.
        insertBid(a.getId(), bidder.getId(), new BigDecimal("50.00"), "test-" + UUID.randomUUID());

        Order order = TestDataFactory.makeOrder(Order.Status.PENDING);
        order.setAuctionId(a.getId());
        order.setBuyerId(bidder.getId());
        order.setFinalPrice(new BigDecimal("50.00"));
        Order saved = orderRepository.save(order);

        // Backdate the row to 31 minutes ago — created_at has no JPA setter
        // (the column is `insertable=false, updatable=false`) so we patch
        // the DB directly.
        Instant backdated = Instant.now().minus(31, ChronoUnit.MINUTES);
        jdbcTemplate.update("UPDATE order_tbl SET created_at = ? WHERE id = ?",
            Timestamp.from(backdated), saved.getId());

        // Act
        scheduler.check();

        // Assert: order is TIMEOUT, persisted to DB.
        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Order.Status.TIMEOUT);

        // Assert: bidder's frozen balance is back to 0.
        Wallet reloadedWallet = walletRepository.findById(bidder.getId()).orElseThrow();
        assertThat(reloadedWallet.getFrozenBalance())
            .as("scheduler must unfreeze the bid's frozenBalance")
            .isEqualByComparingTo("0.00");
        assertThat(reloadedWallet.getBalance())
            .as("unfreeze moves funds back to balance, not destroy them")
            .isEqualByComparingTo("50.00");

        // Assert: a BID_UNFREEZE wallet transaction was recorded for audit.
        List<WalletTransaction> txs = walletTxRepository.findAll();
        assertThat(txs).hasSize(1);
        assertThat(txs.get(0).getType()).isEqualTo(WalletTransaction.Type.BID_UNFREEZE);
        assertThat(txs.get(0).getAmount()).isEqualByComparingTo("50.00");

        // Assert: the OrderEventListener chained an AuctionReListedEvent
        // for the underlying auction.
        assertThat(relistEventRecorder.receivedAuctionIds())
            .as("OrderEventListener.onTimeout must publish AuctionReListedEvent for the auction")
            .contains(a.getId());
    }

    @Test
    void does_nothing_when_no_pending_orders_old_enough() {
        // Arrange: a fresh PENDING order (created_at = now, well inside
        // the 30-minute window) and a no-orders control case.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        Order fresh = TestDataFactory.makeOrder(Order.Status.PENDING);
        fresh.setAuctionId(a.getId());
        fresh.setBuyerId(bidder.getId());
        fresh.setFinalPrice(new BigDecimal("10.00"));
        Order saved = orderRepository.save(orderRepository.save(fresh));
        // created_at is now() from the DB DEFAULT — must not be touched.

        // Act
        scheduler.check();

        // Assert: order is still PENDING, no relist event was fired.
        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Order.Status.PENDING);
        assertThat(relistEventRecorder.receivedAuctionIds())
            .as("a fresh PENDING order must not trigger a relist")
            .isEmpty();
    }

    @Test
    void does_nothing_when_no_pending_orders_at_all() {
        // Arrange: no orders in the DB. Bidder+wallet exist so a stray
        // unfreeze would be visible, but no bids either.
        userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        // Act
        scheduler.check();

        // Assert: no relist events.
        assertThat(relistEventRecorder.receivedAuctionIds()).isEmpty();
    }

    /**
     * Mirrors {@code BidService.insertBidRecord} — JdbcTemplate insert that
     * bypasses Hibernate's composite-id+IDENTITY limitation. The createdAt
     * column is DB-managed (CURRENT_TIMESTAMP(3) default).
     */
    private void insertBid(Long auctionId, Long userId, BigDecimal price, String debounceKey) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement(
                "INSERT INTO bid_record (auction_id, user_id, price, debounce_key) VALUES (?, ?, ?, ?)",
                new String[]{"id"});
            ps.setLong(1, auctionId);
            ps.setLong(2, userId);
            ps.setBigDecimal(3, price);
            ps.setString(4, debounceKey);
            return ps;
        }, kh);
    }
}
