package com.billafrique.billpayments.payment;

import java.math.BigDecimal;
import java.time.Instant;

public record PaymentResponse(
        String paymentId,
        Long walletId,
        String billerCode,
        String customerId,
        BigDecimal amount,
        PaymentStatus status,
        String message,
        String billerReference,
        Instant createdAt,
        Instant updatedAt) {

    static PaymentResponse from(Payment p) {
        return new PaymentResponse(p.getId(), p.getWalletId(), p.getBillerCode(), p.getCustomerId(),
                p.getAmount(), p.getStatus(), p.getStatusMessage(), p.getRequestRef(),
                p.getCreatedAt(), p.getUpdatedAt());
    }
}
