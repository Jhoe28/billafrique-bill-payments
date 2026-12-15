package com.billafrique.billpayments.biller;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for how raw biller responses are classified. */
class BillerClientTest {

    static WireMockServer biller;
    BillerClient client;

    @BeforeAll
    static void start() {
        biller = new WireMockServer(options().dynamicPort());
        biller.start();
        WireMockWarmUp.warmUp(biller);
    }

    @AfterAll
    static void stop() {
        biller.stop();
    }

    @BeforeEach
    void setUp() {
        biller.resetAll();
        client = new BillerClient(RestClient.builder(),
                new BillerProperties(biller.baseUrl(), Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }

    @Test
    void classifiesPayResponses() {
        assertThat(payWith(200, "{\"status\":\"SUCCESS\",\"message\":\"ok\"}")).isEqualTo(BillerOutcome.SUCCESS);
        assertThat(payWith(200, "{\"status\":\"FAILED\",\"message\":\"no\"}")).isEqualTo(BillerOutcome.FAILED);
        assertThat(payWith(200, "{\"status\":\"PENDING\",\"message\":\"wait\"}")).isEqualTo(BillerOutcome.PENDING);
        assertThat(payWith(400, "{\"status\":\"BAD_REQUEST\"}")).isEqualTo(BillerOutcome.REJECTED);
        assertThat(payWith(409, "{\"status\":\"DUPLICATE_REQUEST\"}")).isEqualTo(BillerOutcome.DUPLICATE);
        assertThat(payWith(500, "{\"status\":\"ERROR\"}")).isEqualTo(BillerOutcome.UNKNOWN);
        assertThat(payWith(504, "{\"status\":\"ERROR\"}")).isEqualTo(BillerOutcome.UNKNOWN);
    }

    @Test
    void anythingUnexpectedIsUnknownNeverFailed() {
        // Unknown status value, HTML error page, empty 200: none of these prove the payment failed.
        assertThat(payWith(200, "{\"status\":\"REVERSED\"}")).isEqualTo(BillerOutcome.UNKNOWN);
        assertThat(payWith(502, "<html>Bad Gateway</html>")).isEqualTo(BillerOutcome.UNKNOWN);
        assertThat(payWith(200, "")).isEqualTo(BillerOutcome.UNKNOWN);
    }

    @Test
    void timeoutIsUnknown() {
        biller.stubFor(post(urlEqualTo("/v1/payments"))
                .willReturn(aResponse().withStatus(200).withFixedDelay(2000)
                        .withHeader("Content-Type", "application/json").withBody("{\"status\":\"SUCCESS\"}")));
        assertThat(client.pay("ref", "MTN-AIRTIME", "080", BigDecimal.TEN).outcome()).isEqualTo(BillerOutcome.UNKNOWN);
    }

    @Test
    void connectionRefusedIsUnknown() {
        BillerClient deadBiller = new BillerClient(RestClient.builder(),
                new BillerProperties("http://localhost:1", Duration.ofMillis(300), Duration.ofMillis(300)));
        assertThat(deadBiller.pay("ref", "MTN-AIRTIME", "080", BigDecimal.TEN).outcome()).isEqualTo(BillerOutcome.UNKNOWN);
    }

    @Test
    void classifiesStatusResponses() {
        biller.stubFor(get(urlEqualTo("/v1/payments/a")).willReturn(json(200, "{\"status\":\"SUCCESS\"}")));
        biller.stubFor(get(urlEqualTo("/v1/payments/b")).willReturn(json(404, "{\"status\":\"NOT_FOUND\"}")));
        biller.stubFor(get(urlEqualTo("/v1/payments/c")).willReturn(json(503, "")));
        assertThat(client.getStatus("a").outcome()).isEqualTo(BillerOutcome.SUCCESS);
        assertThat(client.getStatus("b").outcome()).isEqualTo(BillerOutcome.NOT_FOUND);
        assertThat(client.getStatus("c").outcome()).isEqualTo(BillerOutcome.UNKNOWN);
    }

    private BillerOutcome payWith(int http, String body) {
        biller.resetAll();
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(http, body)));
        return client.pay("ref-1", "MTN-AIRTIME", "08031234567", new BigDecimal("500")).outcome();
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int http, String body) {
        return aResponse().withStatus(http).withHeader("Content-Type", "application/json").withBody(body);
    }
}
