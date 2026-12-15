package com.billafrique.billpayments.wallet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Append-only ledger of every movement on a wallet. The balance column is the fast
 * "current state"; this table is the audit trail that explains how we got there.
 */
@Entity
@Table(name = "wallet_transactions", indexes = @Index(name = "idx_wallet_tx_wallet", columnList = "walletId"))
public class WalletTransaction {

    public enum Type { DEBIT, REFUND }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long walletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Type type;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String paymentId;

    @Column(nullable = false)
    private Instant createdAt;

    protected WalletTransaction() {
        // for JPA
    }

    public WalletTransaction(Long walletId, Type type, BigDecimal amount, String paymentId) {
        this.walletId = walletId;
        this.type = type;
        this.amount = amount;
        this.paymentId = paymentId;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getWalletId() { return walletId; }
    public Type getType() { return type; }
    public BigDecimal getAmount() { return amount; }
    public String getPaymentId() { return paymentId; }
    public Instant getCreatedAt() { return createdAt; }
}
