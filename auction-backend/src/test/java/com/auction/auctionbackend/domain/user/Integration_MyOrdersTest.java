package com.auction.auctionbackend.domain.user;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.domain.order.dto.OrderResponse;
import com.auction.auctionbackend.error.ApiResponse;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@code GET /api/user/{id}/orders} (Gap 3, v1.2).
 *
 * <p>Seeds two orders for a single buyer with deterministic order-of-creation,
 * drives the {@link UserController#myOrders} controller method, and verifies
 * the response carries both orders in descending {@code createdAt} order.
 *
 * <p>The controller is exercised directly (not via {@code TestRestTemplate})
 * so the test stays decoupled from the JWT / security layer — the endpoint's
 * authorisation contract is covered by the security-layer tests, and this
 * test focuses on the repository wiring and {@link OrderResponse#from}
 * projection logic that Gap 3 introduced.
 */
class Integration_MyOrdersTest extends AbstractIntegrationTest {

    @Autowired UserController userController;
    @Autowired OrderRepository orderRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired UserRepository userRepository;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    @Transactional
    void cleanTestData() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    @Test
    void my_orders_returns_buyer_orders_in_descending_created_at_order() {
        // Arrange: seed the buyer + two auctions (order_tbl.auction_id has a
        // FK -> auction.id and is UNIQUE, so each order needs its own auction).
        // We sleep 50 ms between the two order saves so the DB-managed
        // CURRENT_TIMESTAMP(3) on createdAt is strictly monotonic and the
        // ORDER BY created_at DESC has a deterministic answer.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Long buyerId = buyer.getId();

        Auction firstAuction = TestDataFactory.makeAuction(Auction.Status.ENDED);
        firstAuction.setSellerId(seller.getId());
        firstAuction = auctionRepository.save(firstAuction);

        Auction secondAuction = TestDataFactory.makeAuction(Auction.Status.ENDED);
        secondAuction.setSellerId(seller.getId());
        secondAuction = auctionRepository.save(secondAuction);

        Order first = TestDataFactory.makeOrder(Order.Status.PENDING);
        first.setAuctionId(firstAuction.getId());
        first.setBuyerId(buyerId);
        first.setFinalPrice(new BigDecimal("100.00"));
        Order savedFirst = orderRepository.save(first);

        try {
            Thread.sleep(50);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }

        Order second = TestDataFactory.makeOrder(Order.Status.PAID);
        second.setAuctionId(secondAuction.getId());
        second.setBuyerId(buyerId);
        second.setFinalPrice(new BigDecimal("200.00"));
        second.setPaidAmount(new BigDecimal("200.00"));
        second.setTransactionId("txn-200");
        Order savedSecond = orderRepository.save(second);

        // Act: call the controller method that backs GET /api/user/{id}/orders.
        ApiResponse<List<OrderResponse>> resp = userController.myOrders(buyerId);

        // Assert (envelope): 0 / "成功" / non-null data.
        assertThat(resp).isNotNull();
        assertThat(resp.code()).isEqualTo(0);
        assertThat(resp.data()).isNotNull().hasSize(2);

        // Assert (order): newest first — the second order (txn-200) comes back
        // before the first one.
        OrderResponse newest = resp.data().get(0);
        OrderResponse oldest = resp.data().get(1);

        assertThat(newest.id()).isEqualTo(savedSecond.getId());
        assertThat(newest.buyerId()).isEqualTo(buyerId);
        assertThat(newest.finalPrice()).isEqualByComparingTo("200.00");
        assertThat(newest.status()).isEqualTo("PAID");
        assertThat(newest.transactionId()).isEqualTo("txn-200");

        assertThat(oldest.id()).isEqualTo(savedFirst.getId());
        assertThat(oldest.buyerId()).isEqualTo(buyerId);
        assertThat(oldest.finalPrice()).isEqualByComparingTo("100.00");
        assertThat(oldest.status()).isEqualTo("PENDING");
    }
}
