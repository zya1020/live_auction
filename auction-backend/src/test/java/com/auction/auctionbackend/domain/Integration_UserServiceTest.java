package com.auction.auctionbackend.domain;

import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.user.UserService;
import com.auction.auctionbackend.domain.user.dto.LoginRequest;
import com.auction.auctionbackend.domain.user.dto.LoginResponse;
import com.auction.auctionbackend.domain.user.dto.RegisterRequest;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.domain.wallet.WalletTransactionRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration coverage for {@link UserService}. Runs against the docker-compose
 * MySQL/Redis (see {@code application-test.yml}) — the same configuration the
 * application uses in development — so registration, login, and the
 * auto-create-wallet side effect all hit the real database.
 *
 * <p>The test class lives in the {@code com.auction.auctionbackend.domain}
 * package (per plan Task 1.1) rather than under a per-feature sub-package,
 * so the directory layout mirrors the plan's test path.
 */
class Integration_UserServiceTest extends AbstractIntegrationTest {

    @Autowired UserService userService;
    @Autowired UserRepository userRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository walletTransactionRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /**
     * Wipe the test phones / wallets between runs. The plan's tests use hard-coded
     * phone numbers so a second run would otherwise fail the unique-phone check
     * (DB is not rolled back — the test base uses real MySQL).
     */
    @BeforeEach
    @Transactional
    void cleanTestData() {
        // 绕开 FK 链直接 TRUNCATE（MySQL InnoDB TRUNCATE 不绕过 FK，需先关）
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "auction_rule", "bid_record", "wallet_transaction", "wallet", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    @Test
    void register_creates_user_and_wallet() {
        LoginResponse resp = userService.register(
            new RegisterRequest("13900139000", "测试用户"));
        assertThat(resp.getUserId()).isNotNull();
        assertThat(resp.getToken()).isNotBlank();
        assertThat(walletRepository.findById(resp.getUserId())).isPresent();
    }

    @Test
    void register_duplicate_phone_throws_10002() {
        userService.register(new RegisterRequest("13900139001", "甲"));
        assertThatThrownBy(() ->
            userService.register(new RegisterRequest("13900139001", "乙")))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(10002);
    }

    @Test
    void login_with_existing_phone_returns_token() {
        userService.register(new RegisterRequest("13900139002", "用户B"));
        LoginResponse resp = userService.login(new LoginRequest("13900139002"));
        assertThat(resp.getUserId()).isNotNull();
        assertThat(resp.getToken()).isNotBlank();
    }

    @Test
    void login_with_unknown_phone_throws_404() {
        assertThatThrownBy(() -> userService.login(new LoginRequest("13900139999")))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40403);
    }
}
