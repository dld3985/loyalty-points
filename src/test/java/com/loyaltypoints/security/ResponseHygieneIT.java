package com.loyaltypoints.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.TestApp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** What a response gives away, and what it never does. SEC-04, SEC-07, SEC-09. */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class ResponseHygieneIT {

    private static final List<String> INTERNALS = List.of(
            "Exception",
            "org.springframework",
            "com.loyaltypoints",
            "java.",
            "SQL",
            "postgres",
            "jdbc",
            "Tomcat",
            "at com.",
            "stackTrace",
            "trace");

    private final TestApp app = TestApp.shared();

    private final Http api = app.http();

    @Test
    @DisplayName(
            "SEC-04 every error response is a problem document with a code and correlation id, and reveals no class names, SQL, stack traces or server software")
    void errorsRevealNoInternals() {
        String customer = TestApp.unique("sec-leak");
        List<Response> responses = List.of(
                api.get("/api/v1/customers/" + customer + "/balance"),
                api.get("/api/v1/nope"),
                api.get("/nope"),
                api.get("/error"),
                api.postJson("/api/v1/customers/" + customer + "/purchases", "{\"amount\":"),
                api.postJson(
                        "/api/v1/customers/" + customer + "/purchases",
                        "{\"purchaseId\":\"o-1\",\"amount\":\"abc\",\"currency\":\"USD\"}"),
                api.postJson(
                        "/api/v1/customers/" + customer + "/purchases",
                        "{\"purchaseId\":\"o-1\",\"amount\":5,\"currency\":\"USD\",\"occurredAt\":\"yesterday\"}"),
                api.send("PUT", "/api/v1/rewards", "{}", "application/json"),
                api.send("POST", "/api/v1/customers/" + customer + "/purchases", "<a/>", "application/xml"),
                api.get("/api/v1/customers/%2e%2e%2f%2e%2e%2fetc%2fpasswd/balance"),
                api.get("/api/v1/customers/a%00b/balance"),
                api.get("/api/v1/customers/" + customer + "/activity?=&before=10"),
                api.get("/api/v1/customers?=&after=x"),
                api.get("/api/v1/customers/" + "a".repeat(300) + "/balance"));

        assertThat(responses).allSatisfy(r -> {
            assertThat(r.status()).isBetween(400, 499);
            assertThat(r.header("Content-Type")).startsWith("application/problem+json");
            assertThat(r.code()).isNotBlank();
            assertThat(r.json().path("correlationId").asString()).isNotBlank().isEqualTo(r.header("X-Correlation-Id"));
            assertThat(r.body()).doesNotContain(INTERNALS);
            assertThat(r.header("Server")).isNull();
        });
    }

    @Test
    @DisplayName("SEC-07 every response carries hardening headers and nothing is cacheable")
    void securityHeaders() {
        for (Response response : List.of(
                api.get("/api/v1/rewards"), api.get("/api/v1/nope"), api.get("/api/v1/customers/a%00b/balance"))) {
            assertThat(response.header("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(response.header("X-Frame-Options")).isEqualTo("DENY");
            assertThat(response.header("Content-Security-Policy")).contains("default-src 'none'");
            assertThat(response.header("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(response.header("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
            assertThat(response.header("Cache-Control")).isEqualTo("no-store");
            assertThat(response.header("Access-Control-Allow-Origin")).isNull();
        }
    }

    @Test
    @DisplayName("SEC-09 only the health endpoint is exposed by the management interface, without details")
    void onlyHealthIsExposed() {
        for (String path : List.of(
                "/actuator/env",
                "/actuator/beans",
                "/actuator/heapdump",
                "/actuator/configprops",
                "/actuator/loggers",
                "/actuator/metrics",
                "/actuator/shutdown",
                "/actuator/info",
                "/actuator")) {
            assertThat(api.get(path).status()).as(path).isEqualTo(404);
        }
        assertThat(api.get("/actuator/health").body()).doesNotContain("postgres", "jdbc", "validationQuery", "details");
    }
}
