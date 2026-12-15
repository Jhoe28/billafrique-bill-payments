package com.billafrique.billpayments.payment;

import com.billafrique.billpayments.wallet.Wallet;
import com.billafrique.billpayments.wallet.WalletRepository;
import com.billafrique.billpayments.wallet.WalletTransaction;
import com.billafrique.billpayments.wallet.WalletTransactionRepository;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests: real HTTP into our API, real H2 database, and a WireMock server
 * playing the biller so every response type in the brief can be reproduced on demand.
 * The scheduler is off: each test calls the reconciler itself, so nothing is timing-dependent.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PaymentFlowIntegrationTest {

    static final WireMockServer biller = new WireMockServer(options().dynamicPort());

    static {
        biller.start();
        com.billafrique.billpayments.biller.WireMockWarmUp.warmUp(biller);
    }

    @AfterAll
    static void stopBiller() {
        biller.stop();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("billpay.biller.base-url", biller::baseUrl);
        registry.add("billpay.biller.read-timeout", () -> "1500ms");
        registry.add("billpay.reconciler.enabled", () -> "false");
        registry.add("billpay.reconciler.initial-delay", () -> "0s");
        registry.add("billpay.reconciler.processing-timeout", () -> "0s");
        registry.add("billpay.reconciler.max-attempts", () -> "3");
    }

    @Autowired MockMvc mvc;
    @Autowired WalletRepository wallets;
    @Autowired WalletTransactionRepository walletTransactions;
    @Autowired PaymentRepository payments;
    @Autowired PaymentReconciler reconciler;
    @Autowired PaymentService paymentService;
    @Autowired PaymentStateManager stateManager;

    @BeforeEach
    void reset() {
        biller.resetAll();
        payments.deleteAll();
        walletTransactions.deleteAll();
    }

    // ---------------------------------------------------------------- happy path and definite failures

    @Test
    void successfulPaymentDebitsWallet() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "SUCCESS", "Payment successful");

        String paymentId = pay(walletId, "08031234561", "500", 201, "SUCCESSFUL");

        assertBalance(walletId, "4500.00");
        Payment p = payments.findById(paymentId).orElseThrow();
        biller.verify(1, postRequestedFor(urlEqualTo("/v1/payments"))
                .withRequestBody(matchingJsonPath("$.requestRef", equalTo(p.getRequestRef())))
                .withRequestBody(matchingJsonPath("$.billerCode", equalTo("MTN-AIRTIME")))
                .withRequestBody(matchingJsonPath("$.customerId", equalTo("08031234561")))
                .withRequestBody(matchingJsonPath("$.amount", equalTo("500"))));
    }

    @Test
    void billerFailedStatusRefundsWallet() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "FAILED", "Invalid customer number");

        String paymentId = pay(walletId, "08031234566", "500", 201, "FAILED");

        assertBalance(walletId, "5000.00");
        assertThat(walletTransactions.findByPaymentId(paymentId))
                .extracting(WalletTransaction::getType)
                .containsExactlyInAnyOrder(WalletTransaction.Type.DEBIT, WalletTransaction.Type.REFUND);
    }

    @Test
    void biller400IsADefiniteFailureAndRefunds() throws Exception {
        Long walletId = newWallet("5000.00");
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(400,
                "{\"status\":\"BAD_REQUEST\",\"message\":\"requestRef, billerCode, customerId and amount are required\"}")));

        pay(walletId, "08031234561", "500", 201, "FAILED");

        assertBalance(walletId, "5000.00");
    }

    @Test
    void insufficientFundsIsRejectedWithoutCallingBiller() throws Exception {
        Long walletId = newWallet("100.00");

        mvc.perform(payRequest(UUID.randomUUID().toString(), walletId, "08031234561", "500"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Insufficient funds"));

        assertBalance(walletId, "100.00");
        assertThat(payments.count()).isZero();
        biller.verify(0, postRequestedFor(urlEqualTo("/v1/payments")));
    }

    @Test
    void unknownWalletIs404() throws Exception {
        mvc.perform(payRequest(UUID.randomUUID().toString(), 999_999L, "08031234561", "500"))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidRequestsAre400() throws Exception {
        Long walletId = newWallet("5000.00");
        // negative amount
        mvc.perform(payRequest(UUID.randomUUID().toString(), walletId, "08031234561", "-5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").exists());
        // missing Idempotency-Key header
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/payments").contentType(MediaType.APPLICATION_JSON)
                        .content(body(walletId, "08031234561", "500")))
                .andExpect(status().isBadRequest());
        biller.verify(0, postRequestedFor(urlEqualTo("/v1/payments")));
    }

    // ---------------------------------------------------------------- uncertain outcomes + reconciliation

    @Test
    void pendingPaymentIsReconciledToSuccess() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "PENDING", "Payment is being processed");

        String paymentId = pay(walletId, "08031234561", "500", 202, "PENDING");
        assertBalance(walletId, "4500.00");

        stubStatus(200, "SUCCESS", "Payment successful");
        reconciler.reconcileDuePayments();

        assertStatus(paymentId, PaymentStatus.SUCCESSFUL);
        assertBalance(walletId, "4500.00");
    }

    @Test
    void pendingPaymentThatLaterFailsIsRefunded() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "PENDING", "Payment is being processed");
        String paymentId = pay(walletId, "08031234561", "500", 202, "PENDING");

        stubStatus(200, "FAILED", "Biller could not complete payment");
        reconciler.reconcileDuePayments();

        assertStatus(paymentId, PaymentStatus.FAILED);
        assertBalance(walletId, "5000.00");
    }

    @Test
    void biller500IsNotRefundedAndIsResubmittedWithSameRequestRefWhenBillerHasNoRecord() throws Exception {
        Long walletId = newWallet("5000.00");
        biller.stubFor(post(urlEqualTo("/v1/payments"))
                .willReturn(json(500, "{\"status\":\"ERROR\",\"message\":\"Internal server error\"}")));

        String paymentId = pay(walletId, "08031234568", "500", 202, "UNKNOWN");
        assertBalance(walletId, "4500.00"); // NOT refunded: a 5xx doesn't prove it failed

        // Biller says it never recorded it, and now accepts the retry.
        biller.resetAll();
        biller.stubFor(get(urlPathMatching("/v1/payments/.+"))
                .willReturn(json(404, "{\"status\":\"NOT_FOUND\",\"message\":\"No payment found for this requestRef\"}")));
        stubPay(200, "SUCCESS", "Payment successful");
        reconciler.reconcileDuePayments();

        assertStatus(paymentId, PaymentStatus.SUCCESSFUL);
        assertBalance(walletId, "4500.00");
        String ref = payments.findById(paymentId).orElseThrow().getRequestRef();
        biller.verify(1, postRequestedFor(urlEqualTo("/v1/payments"))
                .withRequestBody(matchingJsonPath("$.requestRef", equalTo(ref)))); // the retry reused the same ref
    }

    @Test
    void timeoutButProcessedIsNotRefundedAndIsNotPaidTwice() throws Exception {
        Long walletId = newWallet("5000.00");
        // The biller takes longer than our 1s read timeout (it still processes the payment).
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(
                json(504, "{\"status\":\"ERROR\",\"message\":\"Gateway timeout\"}").withFixedDelay(2500)));

        String paymentId = pay(walletId, "08031234569", "500", 202, "UNKNOWN");
        assertBalance(walletId, "4500.00");

        stubStatus(200, "SUCCESS", "Payment successful");
        reconciler.reconcileDuePayments();

        assertStatus(paymentId, PaymentStatus.SUCCESSFUL);
        assertBalance(walletId, "4500.00");
        biller.verify(1, postRequestedFor(urlEqualTo("/v1/payments"))); // no second payment sent
        biller.verify(1, getRequestedFor(urlPathMatching("/v1/payments/.+")));
    }

    @Test
    void resubmitThatGets409IsCheckedAgainOnNextRun() throws Exception {
        Long walletId = newWallet("5000.00");
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(503, "")));
        String paymentId = pay(walletId, "08031234561", "500", 202, "UNKNOWN");

        // Status says not found, but by the time we re-submit the original has landed: 409.
        biller.resetAll();
        biller.stubFor(get(urlPathMatching("/v1/payments/.+"))
                .willReturn(json(404, "{\"status\":\"NOT_FOUND\",\"message\":\"No payment found\"}")));
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(409,
                "{\"status\":\"DUPLICATE_REQUEST\",\"message\":\"A payment with this requestRef already exists\"}")));
        reconciler.reconcileDuePayments();
        assertStatus(paymentId, PaymentStatus.UNKNOWN);
        assertBalance(walletId, "4500.00");

        stubStatus(200, "SUCCESS", "Payment successful");
        reconciler.reconcileDuePayments();
        assertStatus(paymentId, PaymentStatus.SUCCESSFUL);
    }

    @Test
    void givesUpAfterMaxAttemptsWithoutRefunding() throws Exception {
        Long walletId = newWallet("5000.00");
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(500, "{}")));
        biller.stubFor(get(urlPathMatching("/v1/payments/.+")).willReturn(json(500, "{}")));
        String paymentId = pay(walletId, "08031234561", "500", 202, "UNKNOWN");

        for (int i = 0; i < 3; i++) {
            reconciler.reconcileDuePayments();
        }

        assertStatus(paymentId, PaymentStatus.MANUAL_REVIEW);
        assertBalance(walletId, "4500.00");
        assertThat(reconciler.reconcileDuePayments()).isZero(); // no longer picked up
    }

    @Test
    void paymentStuckInProcessingAfterACrashIsRecovered() {
        Long walletId = newWallet("5000.00");
        // Simulate a crash: wallet debited + payment saved, but the biller was never called.
        Payment stuck = stateManager.createAndDebit(UUID.randomUUID().toString(),
                new PayBillRequest(walletId, "MTN-AIRTIME", "08031234561", new BigDecimal("500")));

        biller.stubFor(get(urlPathMatching("/v1/payments/.+"))
                .willReturn(json(404, "{\"status\":\"NOT_FOUND\",\"message\":\"No payment found\"}")));
        stubPay(200, "SUCCESS", "Payment successful");
        reconciler.reconcileDuePayments();

        assertStatus(stuck.getId(), PaymentStatus.SUCCESSFUL);
        assertBalance(walletId, "4500.00");
    }

    // ---------------------------------------------------------------- idempotency and concurrency

    @Test
    void retryWithSameIdempotencyKeyDoesNotChargeTwice() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "SUCCESS", "Payment successful");
        String key = UUID.randomUUID().toString();

        MvcResult first = mvc.perform(payRequest(key, walletId, "08031234561", "500"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn();
        MvcResult second = mvc.perform(payRequest(key, walletId, "08031234561", "500"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn();

        assertThat(paymentIdOf(second)).isEqualTo(paymentIdOf(first));
        assertBalance(walletId, "4500.00");
        biller.verify(1, postRequestedFor(urlEqualTo("/v1/payments")));
    }

    @Test
    void reusingIdempotencyKeyForADifferentPaymentIsRejected() throws Exception {
        Long walletId = newWallet("5000.00");
        stubPay(200, "SUCCESS", "Payment successful");
        String key = UUID.randomUUID().toString();

        mvc.perform(payRequest(key, walletId, "08031234561", "500")).andExpect(status().isCreated());
        mvc.perform(payRequest(key, walletId, "08031234561", "900"))
                .andExpect(status().isUnprocessableContent());

        assertBalance(walletId, "4500.00");
    }

    @Test
    void concurrentPaymentsNeverOverdrawTheWallet() throws Exception {
        Long walletId = newWallet("1000.00");
        stubPay(200, "SUCCESS", "Payment successful");

        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> {
                try {
                    paymentService.pay(UUID.randomUUID().toString(),
                            new PayBillRequest(walletId, "MTN-AIRTIME", "08031234561", new BigDecimal("200")));
                    return true;
                } catch (com.billafrique.billpayments.wallet.InsufficientFundsException e) {
                    return false;
                }
            });
        }
        int succeeded = 0;
        for (Future<Boolean> f : pool.invokeAll(tasks)) {
            if (f.get()) succeeded++;
        }
        pool.shutdown();

        assertThat(succeeded).isEqualTo(5); // 1000 / 200
        assertBalance(walletId, "0.00");
    }

    // ---------------------------------------------------------------- helpers

    private Long newWallet(String balance) {
        return wallets.save(new Wallet("Test User", new BigDecimal(balance), "NGN")).getId();
    }

    private String pay(Long walletId, String customerId, String amount, int expectedHttp, String expectedStatus) throws Exception {
        MvcResult result = mvc.perform(payRequest(UUID.randomUUID().toString(), walletId, customerId, amount))
                .andExpect(status().is(expectedHttp))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andReturn();
        return paymentIdOf(result);
    }

    private org.springframework.test.web.servlet.RequestBuilder payRequest(String key, Long walletId, String customerId, String amount) {
        return MockMvcRequestBuilders.post("/api/v1/payments")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(walletId, customerId, amount));
    }

    private static String body(Long walletId, String customerId, String amount) {
        return """
                {"walletId": %d, "billerCode": "MTN-AIRTIME", "customerId": "%s", "amount": %s}
                """.formatted(walletId, customerId, amount);
    }

    private static String paymentIdOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.paymentId");
    }

    private void assertBalance(Long walletId, String expected) {
        assertThat(wallets.findById(walletId).orElseThrow().getBalance()).isEqualByComparingTo(expected);
    }

    private void assertStatus(String paymentId, PaymentStatus expected) {
        assertThat(payments.findById(paymentId).orElseThrow().getStatus()).isEqualTo(expected);
    }

    private static void stubPay(int http, String status, String message) {
        biller.stubFor(post(urlEqualTo("/v1/payments")).willReturn(json(http,
                "{\"requestRef\":\"x\",\"status\":\"" + status + "\",\"message\":\"" + message + "\"}")));
    }

    private static void stubStatus(int http, String status, String message) {
        biller.stubFor(get(urlPathMatching("/v1/payments/.+")).willReturn(json(http,
                "{\"requestRef\":\"x\",\"status\":\"" + status + "\",\"message\":\"" + message + "\"}")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int http, String body) {
        return aResponse().withStatus(http).withHeader("Content-Type", "application/json").withBody(body);
    }
}
