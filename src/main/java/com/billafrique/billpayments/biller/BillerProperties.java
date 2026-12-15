package com.billafrique.billpayments.biller;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "billpay.biller")
public record BillerProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {
}
