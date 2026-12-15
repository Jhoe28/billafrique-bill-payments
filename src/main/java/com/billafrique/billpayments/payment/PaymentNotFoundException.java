package com.billafrique.billpayments.payment;

public class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException(String paymentId) {
        super("Payment " + paymentId + " not found");
    }
}
