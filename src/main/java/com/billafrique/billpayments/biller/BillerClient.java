package com.billafrique.billpayments.biller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;

/**
 * HTTP client for the third-party biller. It never throws for biller problems: every
 * response, timeout or network error is translated into a {@link BillerOutcome} so the
 * payment logic can decide what to do with the money.
 */
@Component
public class BillerClient {

    private static final Logger log = LoggerFactory.getLogger(BillerClient.class);

    private final RestClient restClient;

    public BillerClient(RestClient.Builder builder, BillerProperties props) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(props.connectTimeout());
        requestFactory.setReadTimeout(props.readTimeout()); // a slow biller must not hang our threads
        this.restClient = builder
                .baseUrl(props.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    /** POST /v1/payments */
    public BillerResponse pay(String requestRef, String billerCode, String customerId, BigDecimal amount) {
        var body = new PayRequest(requestRef, billerCode, customerId, amount);
        try {
            BillerResponse response = restClient.post()
                    .uri("/v1/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        ApiBody apiBody = readBodySafely(res);
                        return switch (status.value()) {
                            case 200, 201 -> fromStatusField(apiBody);
                            case 400 -> new BillerResponse(BillerOutcome.REJECTED, messageOf(apiBody, "Rejected by biller"));
                            case 409 -> new BillerResponse(BillerOutcome.DUPLICATE, messageOf(apiBody, "Duplicate requestRef"));
                            default -> BillerResponse.unknown("Biller returned HTTP " + status.value()
                                    + (apiBody != null && apiBody.message() != null ? ": " + apiBody.message() : ""));
                        };
                    });
            log.info("Biller pay requestRef={} -> {} ({})", requestRef, response.outcome(), response.message());
            return response;
        } catch (RestClientException e) {
            // Timeouts and connection failures land here. The request may have reached the biller.
            log.warn("Biller pay requestRef={} -> UNKNOWN ({})", requestRef, e.getMessage());
            return BillerResponse.unknown("Biller call failed: " + e.getClass().getSimpleName());
        }
    }

    /** GET /v1/payments/{requestRef} */
    public BillerResponse getStatus(String requestRef) {
        try {
            BillerResponse response = restClient.get()
                    .uri("/v1/payments/{ref}", requestRef)
                    .exchange((request, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        ApiBody apiBody = readBodySafely(res);
                        return switch (status.value()) {
                            case 200 -> fromStatusField(apiBody);
                            case 404 -> new BillerResponse(BillerOutcome.NOT_FOUND, messageOf(apiBody, "No record at biller"));
                            default -> BillerResponse.unknown("Biller status check returned HTTP " + status.value());
                        };
                    });
            log.info("Biller status requestRef={} -> {} ({})", requestRef, response.outcome(), response.message());
            return response;
        } catch (RestClientException e) {
            log.warn("Biller status requestRef={} -> UNKNOWN ({})", requestRef, e.getMessage());
            return BillerResponse.unknown("Biller status check failed: " + e.getClass().getSimpleName());
        }
    }

    private static BillerResponse fromStatusField(ApiBody body) {
        if (body == null || body.status() == null) {
            return BillerResponse.unknown("Biller returned 200 with an unreadable body");
        }
        return switch (body.status()) {
            case "SUCCESS" -> new BillerResponse(BillerOutcome.SUCCESS, body.message());
            case "FAILED" -> new BillerResponse(BillerOutcome.FAILED, body.message());
            case "PENDING" -> new BillerResponse(BillerOutcome.PENDING, body.message());
            // A status we don't recognise is not proof of failure, so don't refund on it.
            default -> BillerResponse.unknown("Unrecognised biller status: " + body.status());
        };
    }

    private static ApiBody readBodySafely(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse res) {
        try {
            return res.bodyTo(ApiBody.class);
        } catch (Exception e) {
            log.debug("Could not parse biller response body", e);
            return null; // empty or non-JSON body (e.g. an HTML gateway error page)
        }
    }

    private static String messageOf(ApiBody body, String fallback) {
        return body != null && body.message() != null ? body.message() : fallback;
    }

    record PayRequest(String requestRef, String billerCode, String customerId, BigDecimal amount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApiBody(String requestRef, String status, String message) {}
}
