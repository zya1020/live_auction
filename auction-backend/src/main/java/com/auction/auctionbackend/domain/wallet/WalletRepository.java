package com.auction.auctionbackend.domain.wallet;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;

public interface WalletRepository extends JpaRepository<Wallet, Long> {

    @Modifying
    @Query("UPDATE Wallet w SET w.balance = w.balance - :amount, " +
           "w.frozenBalance = w.frozenBalance + :amount, w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.balance >= :amount")
    int freeze(@Param("userId") Long userId,
               @Param("amount") BigDecimal amount,
               @Param("version") int version);

    @Modifying
    @Query("UPDATE Wallet w SET w.balance = w.balance + :amount, " +
           "w.frozenBalance = w.frozenBalance - :amount, w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.frozenBalance >= :amount")
    int unfreeze(@Param("userId") Long userId,
                 @Param("amount") BigDecimal amount,
                 @Param("version") int version);

    @Modifying
    @Query("UPDATE Wallet w SET w.frozenBalance = w.frozenBalance - :amount, " +
           "w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.frozenBalance >= :amount")
    int deduct(@Param("userId") Long userId,
               @Param("amount") BigDecimal amount,
               @Param("version") int version);
}
