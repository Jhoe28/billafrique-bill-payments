package com.billafrique.billpayments.wallet;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;

public interface WalletRepository extends JpaRepository<Wallet, Long> {

    /**
     * Atomic, race-free debit. The balance check and the subtraction happen in ONE SQL
     * statement, so two concurrent payments can never both pass the check and overdraw
     * the wallet (no read-then-write "lost update").
     *
     * @return 1 if the wallet was debited, 0 if it does not exist or has insufficient funds
     */
    @Modifying(flushAutomatically = true)
    @Query("update Wallet w set w.balance = w.balance - :amount where w.id = :id and w.balance >= :amount")
    int debitIfSufficientFunds(@Param("id") Long id, @Param("amount") BigDecimal amount);

    @Modifying(flushAutomatically = true)
    @Query("update Wallet w set w.balance = w.balance + :amount where w.id = :id")
    int credit(@Param("id") Long id, @Param("amount") BigDecimal amount);
}
