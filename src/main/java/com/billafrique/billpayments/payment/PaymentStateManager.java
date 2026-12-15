package com.billafrique.billpayments.payment;

import com.billafrique.billpayments.biller.BillerResponse;
import com.billafrique.billpayments.wallet.WalletService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * All database writes for a payment live here, each in its own short transaction.
 * The (slow, unreliable) biller HTTP call happens BETWEEN these transactions, never inside one,
 * so we never hold a DB connection or row lock while waiting on a third party.
 */
@Component
public class PaymentStateManager {

    private static final Logger log = LoggerFactory.getLogger(PaymentStateManager.class);

    private final PaymentRepository payments;
    private final WalletService walletService;
    private final ReconcilerProperties props;

    public PaymentStateManager(PaymentRepository payments, WalletService walletService, ReconcilerProperties props) {
        this.payments = payments;
        this.walletService = walletService;
        this.props = props;
    }

    /**
     * Step 1: create the payment and debit the wallet ATOMICALLY. Either both happen or neither.
     * If the idempotency key was already used, the unique constraint fails and the debit rolls back too.
     */
    @Transactional
    public Payment createAndDebit(String idempotencyKey, PayBillRequest req) {
        Payment payment = new Payment(idempotencyKey, req.walletId(), req.billerCode(), req.customerId(),
                req.amount(), Instant.now().plus(props.processingTimeout()));
        payments.saveAndFlush(payment); // flush now so a duplicate key fails here, before we debit
        walletService.debit(req.walletId(), req.amount(), payment.getId());
        log.info("Payment {} created: wallet {} debited {} for {} / {}", payment.getId(), req.walletId(),
                req.amount(), req.billerCode(), req.customerId());
        return payment;
    }

    /**
     * Step 2: record what the biller told us. Safe to call more than once: payments that are no longer
     * active (SUCCESSFUL, FAILED, MANUAL_REVIEW) are never touched again, so a refund can't happen twice.
     */
    @Transactional
    public Payment applyBillerResponse(String paymentId, BillerResponse response, boolean isReconcileAttempt) {
        Payment p = payments.findById(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
        if (!p.getStatus().isActive()) {
            return p;
        }
        if (isReconcileAttempt) {
            p.incrementReconcileAttempts();
        }

        switch (response.outcome()) {
            case SUCCESS -> p.markSuccessful(response.message());
            case FAILED, REJECTED -> {
                // The biller has DEFINITELY not fulfilled the bill, so give the money back (same transaction).
                p.markFailed(response.message());
                walletService.refund(p.getWalletId(), p.getAmount(), p.getId());
            }
            case PENDING -> p.awaitCheck(PaymentStatus.PENDING, response.message(), nextCheckTime(p));
            // We can't tell whether the biller processed it. Keep the money and find out later.
            case UNKNOWN, DUPLICATE, NOT_FOUND -> p.awaitCheck(PaymentStatus.UNKNOWN, response.message(), nextCheckTime(p));
        }

        if (p.getStatus().isActive() && p.getReconcileAttempts() >= props.maxAttempts()) {
            p.markForManualReview("Unresolved after " + p.getReconcileAttempts()
                    + " checks; last biller response: " + response.message());
            log.error("Payment {} needs MANUAL REVIEW (requestRef={})", p.getId(), p.getRequestRef());
        }

        log.info("Payment {} -> {} ({})", p.getId(), p.getStatus(), p.getStatusMessage());
        return p;
    }

    /** Exponential backoff: 2s, 4s, 8s, ... capped at maxDelay. */
    private Instant nextCheckTime(Payment p) {
        int exponent = Math.min(p.getReconcileAttempts(), 20);
        Duration delay = props.initialDelay().multipliedBy(1L << exponent);
        if (delay.compareTo(props.maxDelay()) > 0) {
            delay = props.maxDelay();
        }
        return Instant.now().plus(delay);
    }
}
