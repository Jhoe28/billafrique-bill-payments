package com.billafrique.billpayments.wallet;

import java.math.BigDecimal;

public class InsufficientFundsException extends RuntimeException {
    public InsufficientFundsException(Long walletId, BigDecimal amount) {
        super("Wallet " + walletId + " has insufficient funds for " + amount.toPlainString());
    }
}
