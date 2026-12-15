package com.billafrique.billpayments.wallet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class WalletService {

    private final WalletRepository wallets;
    private final WalletTransactionRepository transactions;

    public WalletService(WalletRepository wallets, WalletTransactionRepository transactions) {
        this.wallets = wallets;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    public Wallet getWallet(Long walletId) {
        return wallets.findById(walletId).orElseThrow(() -> new WalletNotFoundException(walletId));
    }

    @Transactional(readOnly = true)
    public List<WalletTransaction> getTransactions(Long walletId) {
        getWallet(walletId); // 404 if the wallet doesn't exist
        return transactions.findByWalletIdOrderByIdDesc(walletId);
    }

    /** Must run inside the caller's transaction so the debit and the payment insert commit (or roll back) together. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void debit(Long walletId, BigDecimal amount, String paymentId) {
        if (wallets.debitIfSufficientFunds(walletId, amount) == 0) {
            if (!wallets.existsById(walletId)) {
                throw new WalletNotFoundException(walletId);
            }
            throw new InsufficientFundsException(walletId, amount);
        }
        transactions.save(new WalletTransaction(walletId, WalletTransaction.Type.DEBIT, amount, paymentId));
    }

    /** Must run inside the caller's transaction so the refund and the FAILED status commit together. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refund(Long walletId, BigDecimal amount, String paymentId) {
        if (wallets.credit(walletId, amount) == 0) {
            throw new WalletNotFoundException(walletId);
        }
        transactions.save(new WalletTransaction(walletId, WalletTransaction.Type.REFUND, amount, paymentId));
    }
}
