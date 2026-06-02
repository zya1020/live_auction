package com.auction.auctionbackend.domain.wallet;

import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration coverage for {@link WalletService}. Runs against the docker-compose
 * MySQL/Redis (see {@code application-test.yml}).
 *
 * <p>The headline test {@link #concurrent_freeze_only_one_succeeds()} is the live
 * demonstration of design hypothesis H6: with 100 concurrent bidders and 100 yuan
 * available, exactly one {@code freeze} must win and the remaining 99 must surface
 * a business / lock-timeout error. This validates that the version-based CAS in
 * {@code WalletRepository.freeze} serialises correctly even when every thread
 * observes the same {@code version=0} snapshot.
 *
 * <p>{@code cleanTestData} deletes all wallets/users in a fresh transaction so each
 * test starts from an empty database (the underlying MySQL container is shared with
 * the other integration tests and is not rolled back automatically).
 */
class Integration_WalletServiceTest extends AbstractIntegrationTest {

    @Autowired WalletService walletService;
    @Autowired WalletRepository walletRepository;
    @Autowired UserRepository userRepository;
    @Autowired com.auction.auctionbackend.domain.wallet.WalletTransactionRepository walletTransactionRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @BeforeEach
    @Transactional
    void cleanTestData() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "auction_rule", "bid_record", "wallet_transaction", "wallet", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    @Test
    void concurrent_freeze_only_one_succeeds() throws Exception {
        // Arrange: 1 bidder with balance 100.
        User u = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(new BigDecimal("100"));
        walletRepository.save(w);

        // Act: 100 concurrent bidders all try to freeze 100.
        int N = 100;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(N);
        AtomicInteger success = new AtomicInteger();
        for (int i = 0; i < N; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    walletService.freeze(u.getId(), new BigDecimal("100"), 999L);
                    success.incrementAndGet();
                } catch (Exception ignored) {
                    // expected for 99 of 100 (WALLET_INSUFFICIENT or LOCK_TIMEOUT)
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        // Assert: exactly one thread won the CAS race.
        assertThat(success.get()).isEqualTo(1);
        Wallet after = walletRepository.findById(u.getId()).orElseThrow();
        assertThat(after.getBalance()).isEqualByComparingTo("0");
        assertThat(after.getFrozenBalance()).isEqualByComparingTo("100");
    }

    @Test
    void freeze_insufficient_balance_throws_40301() {
        User u = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(new BigDecimal("50"));
        walletRepository.save(w);

        assertThatThrownBy(() -> walletService.freeze(u.getId(), new BigDecimal("100"), 1L))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40301);
    }
}
