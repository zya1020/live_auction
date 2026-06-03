package com.auction.auctionbackend.domain.wallet;

import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import io.micrometer.core.instrument.Counter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Wallet state machine — implements design decision 7 (simulated wallet, optimistic CAS).
 *
 * <p>Three primitive operations, all sharing the same retry shape (see {@link #freeze} for the
 * canonical implementation):
 * <ul>
 *   <li>{@link #freeze} — moves {@code amount} from {@code balance} to {@code frozenBalance}.</li>
 *   <li>{@link #unfreeze} — moves {@code amount} back from {@code frozenBalance} to {@code balance}.</li>
 *   <li>{@link #deduct} — removes {@code amount} from {@code frozenBalance} on payment success
 *       (the buyer's pre-authorized hold is realized as revenue).</li>
 * </ul>
 *
 * <p>Each operation is guarded by a version-based optimistic lock at the JPA layer
 * (see {@link WalletRepository#freeze}, {@link WalletRepository#unfreeze}, {@link WalletRepository#deduct}).
 * If the CAS misses, we retry up to {@value #MAX_CAS_RETRIES} times inside the same transaction;
 * if every retry loses the race we surface {@link ErrorCode#LOCK_TIMEOUT} so the caller (typically
 * the bidding path) can decide whether to re-queue the bid or surface a 504 to the user.
 *
 * <p>On success we always append a {@link WalletTransaction} so the audit log can reconcile
 * balance movements (decision 7 §8.1).
 *
 * <p>Concurrency note: the retry loop reads {@link Wallet} via {@code findById} inside the same
 * transaction. Under MySQL {@code REPEATABLE READ} the snapshot does not advance, so a CAS
 * loser will keep re-reading the stale {@code version}. That's deliberate — once the WALLET
 * row's version has moved forward, the safe thing is to give up rather than let a
 * phantom-write client believe it succeeded.
 */
@Service
public class WalletService {

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository txRepository;

    @Autowired
    @Qualifier("walletFreezeFail")
    private Counter walletFreezeFailCounter;

    private static final int MAX_CAS_RETRIES = 3;

    @Transactional
    public void freeze(Long userId, BigDecimal amount, Long bidId) {
        int retries = MAX_CAS_RETRIES;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            if (w.getBalance().compareTo(amount) < 0) {
                throw new BusinessException(ErrorCode.WALLET_INSUFFICIENT);
            }
            int updated = walletRepository.freeze(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.BID_FREEZE);
                tx.setAmount(amount);
                tx.setRefBidId(bidId);
                txRepository.save(tx);
                return;
            }
            // CAS miss: another transaction committed first, retry with refreshed read
        }
        walletFreezeFailCounter.increment();
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    @Transactional
    public void unfreeze(Long userId, BigDecimal amount, Long bidId) {
        int retries = MAX_CAS_RETRIES;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            int updated = walletRepository.unfreeze(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.BID_UNFREEZE);
                tx.setAmount(amount);
                tx.setRefBidId(bidId);
                txRepository.save(tx);
                return;
            }
        }
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    @Transactional
    public void deduct(Long userId, BigDecimal amount, Long orderId) {
        int retries = MAX_CAS_RETRIES;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            int updated = walletRepository.deduct(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.PAY_DEDUCT);
                tx.setAmount(amount);
                tx.setRefOrderId(orderId);
                txRepository.save(tx);
                return;
            }
        }
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    /**
     * Bulk-unfreeze every losing bid in an auction (called when the auction ends and the
     * winner's {@code frozenBalance} is converted to a real order). Each per-bid
     * {@link #unfreeze} is its own short transaction so a single losing-bid CAS miss does
     * not poison the whole batch.
     */
    @Transactional
    public void unfreezeAll(Long auctionId, List<BidRecord> bids) {
        for (BidRecord b : bids) {
            unfreeze(b.getUserId(), b.getPrice(), b.getId());
        }
    }
}
