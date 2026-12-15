package com.billafrique.billpayments.payment;

public class IdempotencyKeyReuseException extends RuntimeException {
    public IdempotencyKeyReuseException(String key) {
        super("Idempotency-Key '" + key + "' was already used for a different payment request");
    }
}
