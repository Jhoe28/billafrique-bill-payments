package com.billafrique.billpayments.payment;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record PayBillRequest(
        @NotNull Long walletId,
        @NotBlank @Pattern(regexp = "[A-Z0-9-]{2,50}", message = "must be 2-50 chars of A-Z, 0-9 or '-', e.g. MTN-AIRTIME")
        String billerCode,
        @NotBlank @Size(max = 50) String customerId,
        @NotNull @DecimalMin(value = "1.00") @Digits(integer = 15, fraction = 2) BigDecimal amount) {
}
