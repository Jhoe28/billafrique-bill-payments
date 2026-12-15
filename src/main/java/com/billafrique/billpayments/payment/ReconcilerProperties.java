package com.billafrique.billpayments.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "billpay.reconciler")
public record ReconcilerProperties(
        boolean enabled,
        Duration initialDelay,
        Duration maxDelay,
        int maxAttempts,
        Duration processingTimeout,
        int batchSize) {
}
