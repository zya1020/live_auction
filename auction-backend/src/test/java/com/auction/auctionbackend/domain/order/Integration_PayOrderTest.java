package com.auction.auctionbackend.domain.order;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.domain.wallet.WalletTransaction;
import com.auction.auctionbackend.domain.wallet.WalletTransactionRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@link OrderService#pay(Long, Long)} (plan Task 3.2,
 * design §8.4).
 *
 * <p>Scenarios covered:
 * <ol>
 *   <li>{@link #pay_succeeds_deducts_wallet_and_marks_paid} — happy path:
 *       wallet has enough frozen balance; the order is marked PAID, the
 *       frozen balance decreases, and a PAY_DEDUCT transaction is recorded.</li>
 *   <li>{@link #pay_by_non_buyer_is_forbidden} — security check: only the
 *       buyer recorded on the order can pay it.</li>
 *   <li>{@link #pay_already_closed_order_is_rejected} — once an order leaves
 *       {@code PENDING} (e.g. already PAID, CLOSED, or TIMEOUT), a second
 *       pay call must fail with {@link ErrorCode#AUCTION_ENDED}.</li>
 * </ol>
 */
class Integration_PayOrderTest extends AbstractIntegrationTest {

    @Autowired
    OrderService orderService;

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    AuctionRepository auctionRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    WalletRepository walletRepository;

    @Autowired
    WalletTransactionRepository walletTxRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void cleanTestData() {
        // FK-aware truncate; same shape as Integration_OrderServiceTest.
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        for (String key : redis.keys("lock:auction:*")) {
            redis.delete(key);
        }
    }

    @Test
    void pay_succeeds_deducts_wallet_and_marks_paid() {
        // Arrange: seller, auction, winning bidder with a frozen balance.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = TestDataFactory.makeWallet(buyer.getId(), "0");
        // Pre-freeze 100 to mimic the bid-time wallet state. The order's
        // finalPrice is set to 30, so the post-deduct frozen should be 70.
        w.setFrozenBalance(new BigDecimal("100.00"));
        walletRepository.save(w);

        Order order = TestDataFactory.makeOrder(Order.Status.PENDING);
        order.setAuctionId(a.getId());
        order.setBuyerId(buyer.getId());
        order.setFinalPrice(new BigDecimal("30.00"));
        Order saved = orderRepository.save(order);

        // Act
        Order paid = orderService.pay(saved.getId(), buyer.getId());

        // Assert: order row updated (PAID → CLOSED via OrderEventListener)
        assertThat(paid.getStatus()).isEqualTo(Order.Status.CLOSED);
        assertThat(paid.getPaidAmount()).isEqualByComparingTo("30.00");
        assertThat(paid.getTransactionId()).startsWith("MOCK-");
        assertThat(paid.getPaidAt()).isNotNull();

        // Assert: wallet frozen balance decreased by the finalPrice
        Wallet reloadedWallet = walletRepository.findById(buyer.getId()).orElseThrow();
        assertThat(reloadedWallet.getFrozenBalance()).isEqualByComparingTo("70.00");

        // Assert: PAY_DEDUCT wallet transaction recorded for audit
        List<WalletTransaction> txs = walletTxRepository.findAll();
        assertThat(txs).hasSize(1);
        WalletTransaction tx = txs.get(0);
        assertThat(tx.getType()).isEqualTo(WalletTransaction.Type.PAY_DEDUCT);
        assertThat(tx.getAmount()).isEqualByComparingTo("30.00");
        assertThat(tx.getRefOrderId()).isEqualTo(saved.getId());

        // Assert: persisted in DB (a re-read confirms the @Transactional
        // commit landed AND the OrderEventListener chain drove PAID → CLOSED)
        Order reloadedOrder = orderRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloadedOrder.getStatus()).isEqualTo(Order.Status.CLOSED);
    }

    @Test
    void pay_by_non_buyer_is_forbidden() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        User other = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        Order order = TestDataFactory.makeOrder(Order.Status.PENDING);
        order.setAuctionId(a.getId());
        order.setBuyerId(buyer.getId());
        order.setFinalPrice(new BigDecimal("10.00"));
        Order saved = orderRepository.save(order);

        assertThatThrownBy(() -> orderService.pay(saved.getId(), other.getId()))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode")
            .isEqualTo(ErrorCode.FORBIDDEN);

        // Order must still be PENDING; the failed call must not have side
        // effects on the wallet either.
        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Order.Status.PENDING);
        assertThat(reloaded.getPaidAmount()).isNull();
        assertThat(reloaded.getTransactionId()).isNull();
    }

    @Test
    void pay_already_closed_order_is_rejected() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ENDED);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        User buyer = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        Order order = TestDataFactory.makeOrder(Order.Status.CLOSED);
        order.setAuctionId(a.getId());
        order.setBuyerId(buyer.getId());
        order.setFinalPrice(new BigDecimal("10.00"));
        Order saved = orderRepository.save(order);

        assertThatThrownBy(() -> orderService.pay(saved.getId(), buyer.getId()))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode")
            .isEqualTo(ErrorCode.AUCTION_ENDED);
    }
}
