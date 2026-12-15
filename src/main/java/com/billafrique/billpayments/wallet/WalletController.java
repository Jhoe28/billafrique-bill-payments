package com.billafrique.billpayments.wallet;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/wallets")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    /** Endpoint 3: see a wallet's balance. */
    @GetMapping("/{walletId}")
    public WalletResponse getWallet(@PathVariable Long walletId) {
        Wallet w = walletService.getWallet(walletId);
        return new WalletResponse(w.getId(), w.getOwnerName(), w.getBalance(), w.getCurrency());
    }

    /** Extra: the ledger behind the balance (handy to see debits and refunds). */
    @GetMapping("/{walletId}/transactions")
    public List<TransactionResponse> getTransactions(@PathVariable Long walletId) {
        return walletService.getTransactions(walletId).stream()
                .map(t -> new TransactionResponse(t.getId(), t.getType().name(), t.getAmount(), t.getPaymentId(), t.getCreatedAt()))
                .toList();
    }

    public record WalletResponse(Long walletId, String ownerName, BigDecimal balance, String currency) {}

    public record TransactionResponse(Long id, String type, BigDecimal amount, String paymentId, Instant createdAt) {}
}
