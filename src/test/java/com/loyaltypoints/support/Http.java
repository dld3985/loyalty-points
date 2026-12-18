package com.loyaltypoints.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Minimal black-box HTTP client for tests. Knows nothing about the application's classes. */
public final class Http {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Response(int status, HttpHeaders headers, String body) {

        public JsonNode json() {
            return JSON.readTree(body);
        }

        public String code() {
            return json().path("code").asString("");
        }

        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    private final String baseUrl;
    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public Http(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Response get(String path, String... headers) {
        return send("GET", path, null, null, headers);
    }

    public Response postJson(String path, String json, String... headers) {
        return send("POST", path, json, "application/json", headers);
    }

    public Response send(String method, String path, String body, String contentType, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30))
                .method(
                        method,
                        body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        for (int i = 0; i + 1 < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        try {
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (IOException e) {
            throw new IllegalStateException("HTTP " + method + " " + path + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Sends bytes exactly as given over a plain socket and returns everything the server sent
     * before the connection closed. For requests no HTTP client will send, and for answers
     * that are cut short.
     */
    public String raw(String request) {
        URI uri = URI.create(baseUrl);
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        try (Socket socket = new Socket(uri.getHost(), uri.getPort())) {
            socket.setSoTimeout(15_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] buffer = new byte[8192];
            try {
                for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                    received.write(buffer, 0, n);
                }
            } catch (IOException cutShort) {
                // The server dropped the connection; what arrived before that is the answer.
            }
        } catch (IOException e) {
            throw new IllegalStateException("raw request failed", e);
        }
        return received.toString(StandardCharsets.ISO_8859_1);
    }

    // Convenience calls for the loyalty API, used across the test lanes.

    public Response earn(String customerId, String purchaseId, String amount, String... headers) {
        return postJson(
                "/api/v1/customers/" + customerId + "/purchases",
                "{\"purchaseId\":\"" + purchaseId + "\",\"amount\":" + amount + ",\"currency\":\"USD\"}",
                headers);
    }

    public Response balance(String customerId) {
        return get("/api/v1/customers/" + customerId + "/balance");
    }

    public Response refund(String customerId, String purchaseId, String refundId, String amount, String... headers) {
        return postJson(
                "/api/v1/customers/" + customerId + "/purchases/" + purchaseId + "/refunds",
                "{\"refundId\":\"" + refundId + "\",\"amount\":" + amount + ",\"currency\":\"USD\"}",
                headers);
    }

    public Response tier(String customerId) {
        return get("/api/v1/customers/" + customerId + "/tier");
    }

    /** One of a customer's history views: purchases, points, redemptions, refunds, debt, ledger, activity. */
    public Response history(String customerId, String viewAndQuery) {
        return get("/api/v1/customers/" + customerId + "/" + viewAndQuery);
    }

    public long availablePoints(String customerId) {
        Response response = balance(customerId);
        if (response.status() != 200) {
            throw new IllegalStateException("balance returned " + response.status() + ": " + response.body());
        }
        return response.json().path("availablePoints").asLong();
    }

    public Response redeem(String customerId, String idempotencyKey, String rewardCode, String... headers) {
        String[] all = new String[headers.length + 2];
        all[0] = "Idempotency-Key";
        all[1] = idempotencyKey;
        System.arraycopy(headers, 0, all, 2, headers.length);
        return postJson(
                "/api/v1/customers/" + customerId + "/redemptions", "{\"rewardCode\":\"" + rewardCode + "\"}", all);
    }
}
