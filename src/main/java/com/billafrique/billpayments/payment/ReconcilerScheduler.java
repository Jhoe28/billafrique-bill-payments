package com.billafrique.billpayments.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the reconciler on a timer. Turned off in tests so they can drive it step by step. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "billpay.reconciler", name = "enabled", havingValue = "true")
public class ReconcilerScheduler {

    private final PaymentReconciler reconciler;

    public ReconcilerScheduler(PaymentReconciler reconciler) {
        this.reconciler = reconciler;
    }

    @Scheduled(fixedDelayString = "${billpay.reconciler.poll-interval-ms:2000}")
    public void run() {
        reconciler.reconcileDuePayments();
    }
}
