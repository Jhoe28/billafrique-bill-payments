package com.billafrique.billpayments.biller;

import com.github.tomakehurst.wiremock.WireMockServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** The first request to a fresh WireMock is slow (JIT warm-up); do it before tests that assert on timeouts. */
public final class WireMockWarmUp {

    private WireMockWarmUp() {
    }

    public static void warmUp(WireMockServer server) {
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int i = 0; i < 3; i++) {
                client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + "/__admin/health")).build(),
                        HttpResponse.BodyHandlers.discarding());
            }
        } catch (Exception ignored) {
            // best effort
        }
    }
}
