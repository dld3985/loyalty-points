package com.loyaltypoints.acceptance;

import static com.loyaltypoints.acceptance.AcceptanceTarget.unique;
import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** How a failure is reported to a caller, and the health endpoint. Criteria AC-19 and AC-21. */
@Tag("acceptance")
class FailureAndHealthAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-19 WHEN any request fails THEN the body is a problem document with a stable code and the correlation id sent in the header")
    void ac19_errorsAreProblemDocumentsWithCorrelation() {
        Response supplied = api.get(
                "/api/v1/customers/" + unique("nobody") + "/balance", "X-Correlation-Id", "acceptance-corr-0001");
        Response generated = api.get("/api/v1/no-such-route");
        Response wrongMethod = api.send("DELETE", "/api/v1/rewards", null, null);
        Response wrongMedia = api.send("POST", "/api/v1/customers/alice/purchases", "x=1", "text/plain");

        assertThat(supplied.header("Content-Type")).startsWith("application/problem+json");
        assertThat(supplied.header("X-Correlation-Id")).isEqualTo("acceptance-corr-0001");
        assertThat(supplied.json().path("correlationId").asString()).isEqualTo("acceptance-corr-0001");
        assertThat(supplied.json().path("status").asInt()).isEqualTo(404);
        assertThat(supplied.json().path("type").asString()).isEqualTo("urn:loyalty-points:problem:customer-not-found");
        assertThat(supplied.json().path("title").asString()).isNotBlank();

        assertThat(generated.status()).isEqualTo(404);
        assertThat(generated.code()).isEqualTo("NOT_FOUND");
        assertThat(generated.header("X-Correlation-Id"))
                .isNotBlank()
                .isEqualTo(generated.json().path("correlationId").asString());
        assertThat(wrongMethod.status()).isEqualTo(405);
        assertThat(wrongMethod.code()).isEqualTo("METHOD_NOT_ALLOWED");
        assertThat(wrongMedia.status()).isEqualTo(415);
        assertThat(wrongMedia.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    @DisplayName("AC-21 WHEN the service and its database are up THEN the health endpoint reports UP")
    void ac21_health() {
        Response health = api.get("/actuator/health");
        Response readiness = api.get("/actuator/health/readiness");

        assertThat(health.status()).isEqualTo(200);
        assertThat(health.json().path("status").asString()).isEqualTo("UP");
        assertThat(readiness.status()).isEqualTo(200);
    }
}
