package com.auction.auctionbackend.testsupport;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.wallet.Wallet;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Static factory methods for in-memory test fixtures (User, Wallet, Auction).
 *
 * <p>Used by future unit/integration tests to reduce boilerplate. All instances are
 * <em>not yet persisted</em> — the caller is responsible for saving them via the corresponding
 * repository (or, in the case of {@link Wallet}, by relying on cascade save).</p>
 *
 * <p>Identifiers are derived from {@link System#nanoTime()} so successive calls in the same
 * test class do not collide on unique constraints (e.g. {@code user.phone}).</p>
 */
public final class TestDataFactory {

    private TestDataFactory() {}

    public static User makeUser(User.Role role) {
        User u = new User();
        u.setPhone(String.format("138%08d", System.nanoTime() % 100_000_000L));
        u.setNickname("test-" + System.nanoTime());
        u.setRole(role);
        return u;
    }

    public static Wallet makeWallet(Long userId, String balance) {
        Wallet w = new Wallet();
        w.setUserId(userId);
        w.setBalance(new BigDecimal(balance));
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        return w;
    }

    public static Auction makeAuction(Auction.Status status) {
        Auction a = new Auction();
        a.setSellerId(1L);
        a.setTitle("test auction");
        a.setStatus(status);
        a.setStartTime(Instant.now());
        a.setEndTime(Instant.now().plusSeconds(300));
        a.setRelistCount(0);
        return a;
    }

    public static Order makeOrder(Order.Status status) {
        Order o = new Order();
        // auctionId is unique per test method: a unique key on order_tbl.auction_id
        // forbids reusing the same id across tests in the same DB. We add a
        // random tail so the in-memory factory can be called many times.
        o.setAuctionId(System.nanoTime());
        o.setBuyerId(1L);
        o.setFinalPrice(new BigDecimal("10.00"));
        o.setStatus(status);
        o.setPaymentMethod(Order.PaymentMethod.MOCK);
        return o;
    }
}
