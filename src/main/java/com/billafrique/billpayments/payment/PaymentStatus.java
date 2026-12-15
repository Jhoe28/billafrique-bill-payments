package com.billafrique.billpayments.payment;

/**
 * Lifecycle of a bill payment.
 *
 * <pre>
 *   PROCESSING ──► SUCCESSFUL                     (money kept, bill paid)
 *       │      ──► FAILED                         (money refunded)
 *       │      ──► PENDING ─┐                     (biller still working on it)
 *       │      ──► UNKNOWN ─┤                     (biller error / timeout: we don't know yet)
 *       │                   └─► reconciler ──► SUCCESSFUL | FAILED | MANUAL_REVIEW
 * </pre>
 */
public enum PaymentStatus {
    /** Wallet debited; the biller call is in flight (or we crashed mid-call). */
    PROCESSING,
    /** The biller accepted the payment but hasn't finished it. */
    PENDING,
    /** The biller errored or timed out, so the payment may or may not have gone through. Money stays debited. */
    UNKNOWN,
    /** Final: the bill was paid. */
    SUCCESSFUL,
    /** Final: the biller did not fulfil the bill, and the wallet was refunded. */
    FAILED,
    /** The reconciler gave up after max attempts. Money stays debited until a human resolves it. */
    MANUAL_REVIEW;

    /** True while the reconciler should keep working on it. */
    public boolean isActive() {
        return this == PROCESSING || this == PENDING || this == UNKNOWN;
    }

    public boolean isFinal() {
        return this == SUCCESSFUL || this == FAILED;
    }
}
