package com.auction.auctionbackend.domain.order;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link OrderService#createOnAuctionEnd(Long)}
 * (plan Task 3.1, design §8.3, decision H6).
 *
 * <p>The single, most important scenario is
 * {@link #concurrent_create_only_one_succeeds}: spin up N threads that all
 * try to create an order for the same auction at the same instant. The
 * dedup contract is that exactly ONE order row lands in the database, no
 * matter how many callers race. The other 9 callers should each return
 * either the same winning order (the "fast path" double-check) or surface
 * the {@code DataIntegrityViolationException}-driven recovery — in either
 * case the final database state is correct.
 */
class Integration_OrderServiceTest extends AbstractIntegrationTest {

    @Autowired
    OrderService orderService;

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    AuctionRepository auctionRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void cleanTestData() {
        // FK-aware truncate so reruns in the same test DB are idempotent.
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        // Drop any leftover create-order locks from a prior failed run so
        // the Redisson tryLock doesn't inherit a stale lease.
        for (String key : redis.keys("lock:auction:*")) {
            redis.delete(key);
        }
    }

    /**
     * The headline test for Task 3.1 / decision H6. 10 threads race to
     * create an order for the same auction; the database must end up with
     * exactly one row, and that row's {@code final_price} must be the
     * winning bid's price.
     */
    @Test
    void concurrent_create_only_one_succeeds() throws Exception {
        // Arrange: seller, auction, three bidders (b1, b2, b3) with
        // ascending bids. The expected winner is b3 with the highest price.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ENDED);
        auction.setSellerId(seller.getId());
        auctionRepository.save(auction);

        User b1 = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        User b2 = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        User b3 = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        seedBid(auction.getId(), b1.getId(), new BigDecimal("10.00"));
        seedBid(auction.getId(), b2.getId(), new BigDecimal("20.00"));
        seedBid(auction.getId(), b3.getId(), new BigDecimal("30.00"));

        // Act: 10 concurrent callers, gated by a CountDownLatch so they
        // hit the service at (approximately) the same instant.
        final int N = 10;
        final Long auctionId = auction.getId();
        final CountDownLatch ready = new CountDownLatch(N);
        final CountDownLatch go = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(N);
        List<Future<Order>> futures = new ArrayList<>();
        AtomicInteger errors = new AtomicInteger(0);
        for (int i = 0; i < N; i++) {
            Callable<Order> task = () -> {
                ready.countDown();
                go.await();
                return orderService.createOnAuctionEnd(auctionId);
            };
            futures.add(pool.submit(task));
        }
        ready.await(5, TimeUnit.SECONDS);
        go.countDown();
        for (Future<Order> f : futures) {
            try {
                f.get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                errors.incrementAndGet();
            }
        }
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);

        // Assert: exactly one order row, winner = b3.
        List<Order> all = orderRepository.findAll();
        assertThat(all).as("exactly one order must be persisted across %d racing callers", N)
            .hasSize(1);
        Order order = all.get(0);
        assertThat(order.getAuctionId()).isEqualTo(auctionId);
        assertThat(order.getBuyerId()).isEqualTo(b3.getId());
        assertThat(order.getFinalPrice()).isEqualByComparingTo("30");
        assertThat(order.getStatus()).isEqualTo(Order.Status.PENDING);
        assertThat(order.getPaymentMethod()).isEqualTo(Order.PaymentMethod.MOCK);

        // The 9 "loser" callers all either returned the same order (fast
        // path) or threw — the important invariant is the DB state, not
        // the per-thread return value.
        assertThat(errors.get())
            .as("losing threads are allowed to either return the same order OR throw; either is correct")
            .isBetween(0, N - 1);
    }

    /**
     * Calling {@code createOnAuctionEnd} for an auction with no bids
     * returns {@code null} (流拍). The auction row itself is left alone.
     */
    @Test
    void no_bids_returns_null_no_order_persisted() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ENDED);
        auction.setSellerId(seller.getId());
        auctionRepository.save(auction);

        Order result = orderService.createOnAuctionEnd(auction.getId());

        assertThat(result).isNull();
        assertThat(orderRepository.findAll()).isEmpty();
    }

    /**
     * Calling {@code createOnAuctionEnd} twice for the same auction is
     * idempotent — the second call observes the first call's row and
     * returns it without inserting a duplicate. This is the "re-delivered
     * domain event" case the plan calls out.
     */
    @Test
    void second_call_is_idempotent_returns_existing() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ENDED);
        auction.setSellerId(seller.getId());
        auctionRepository.save(auction);
        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        seedBid(auction.getId(), buyer.getId(), new BigDecimal("50.00"));

        Order first = orderService.createOnAuctionEnd(auction.getId());
        Order second = orderService.createOnAuctionEnd(auction.getId());

        assertThat(first).isNotNull();
        assertThat(first.getId()).isEqualTo(second.getId());
        assertThat(orderRepository.findAll()).hasSize(1);
    }

    // --- helpers ---

    private void seedBid(Long auctionId, Long userId, BigDecimal price) {
        jdbcTemplate.update(
            "INSERT INTO bid_record (auction_id, user_id, price, debounce_key) VALUES (?, ?, ?, ?)",
            auctionId, userId, price, "seed-" + System.nanoTime());
    }
}
