package com.billafrique.billpayments.wallet;

public class WalletNotFoundException extends RuntimeException {
    public WalletNotFoundException(Long walletId) {
        super("Wallet " + walletId + " not found");
    }
}
