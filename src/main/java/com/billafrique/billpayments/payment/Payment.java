package com.billafrique.billpayments.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "payments", indexes = @Index(name = "idx_payment_due", columnList = "status, nextCheckAt"))
public class Payment {

    /** Our public ID, returned to the client. */
    @Id
    @Column(length = 36)
    private String id;

    /** Client-supplied key; the UNIQUE constraint makes "same key twice" impossible even under races. */
    @Column(nullable = false, unique = true, length = 100)
    private String idempotencyKey;

    /** Reference we send to the biller. Generated once and reused on every retry, so retries are safe. */
    @Column(nullable = false, unique = true, length = 64)
    private String requestRef;

    @Column(nullable = false)
    private Long walletId;

    @Column(nullable = false, length = 50)
    private String billerCode;

    @Column(nullable = false, length = 50)
    private String customerId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(length = 255)
    private String statusMessage;

    @Column(nullable = false)
    private int reconcileAttempts;

    /** When the reconciler should next look at this payment (null once it's no longer active). */
    private Instant nextCheckAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /** Optimistic locking: if two threads update the same payment, one fails instead of silently overwriting. */
    @Version
    private long version;

    protected Payment() {
        // for JPA
    }

    public Payment(String idempotencyKey, Long walletId, String billerCode, String customerId,
                   BigDecimal amount, Instant nextCheckAt) {
        this.id = UUID.randomUUID().toString();
        this.requestRef = "BA-" + UUID.randomUUID().toString().replace("-", "");
        this.idempotencyKey = idempotencyKey;
        this.walletId = walletId;
        this.billerCode = billerCode;
        this.customerId = customerId;
        this.amount = amount;
        this.status = PaymentStatus.PROCESSING;
        this.statusMessage = "Sending to biller";
        this.nextCheckAt = toDbPrecision(nextCheckAt); // safety net if we crash before recording the biller's answer
        this.createdAt = toDbPrecision(Instant.now());
        this.updatedAt = this.createdAt;
    }

    void markSuccessful(String message) {
        transition(PaymentStatus.SUCCESSFUL, message, null);
    }

    void markFailed(String message) {
        transition(PaymentStatus.FAILED, message, null);
    }

    void markForManualReview(String message) {
        transition(PaymentStatus.MANUAL_REVIEW, message, null);
    }

    void awaitCheck(PaymentStatus newStatus, String message, Instant nextCheckAt) {
        transition(newStatus, message, nextCheckAt);
    }

    void incrementReconcileAttempts() {
        this.reconcileAttempts++;
    }

    private void transition(PaymentStatus newStatus, String message, Instant nextCheckAt) {
        if (!this.status.isActive()) {
            throw new IllegalStateException("Payment " + id + " is already " + status);
        }
        this.status = newStatus;
        this.statusMessage = message;
        this.nextCheckAt = toDbPrecision(nextCheckAt);
        this.updatedAt = toDbPrecision(Instant.now());
    }

    /**
     * The DB stores microseconds and ROUNDS. Truncating first means a stored time is never later than
     * the in-memory one, so "due now" really is due now.
     */
    private static Instant toDbPrecision(Instant t) {
        return t == null ? null : t.truncatedTo(ChronoUnit.MICROS);
    }

    public String getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestRef() { return requestRef; }
    public Long getWalletId() { return walletId; }
    public String getBillerCode() { return billerCode; }
    public String getCustomerId() { return customerId; }
    public BigDecimal getAmount() { return amount; }
    public PaymentStatus getStatus() { return status; }
    public String getStatusMessage() { return statusMessage; }
    public int getReconcileAttempts() { return reconcileAttempts; }
    public Instant getNextCheckAt() { return nextCheckAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
