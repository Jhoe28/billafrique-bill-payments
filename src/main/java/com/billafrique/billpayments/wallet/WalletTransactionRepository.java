package com.billafrique.billpayments.wallet;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long> {

    List<WalletTransaction> findByWalletIdOrderByIdDesc(Long walletId);

    List<WalletTransaction> findByPaymentId(String paymentId);
}
