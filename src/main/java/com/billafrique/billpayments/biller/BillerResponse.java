package com.billafrique.billpayments.biller;

public record BillerResponse(BillerOutcome outcome, String message) {

    public static BillerResponse unknown(String message) {
        return new BillerResponse(BillerOutcome.UNKNOWN, message);
    }
}
