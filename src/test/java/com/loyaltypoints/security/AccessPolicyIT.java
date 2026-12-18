package com.loyaltypoints.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.loyaltypoints.api.http.CustomerRef;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Logs;
import com.loyaltypoints.support.TestApp;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;

/** The seam where a deployment adds authentication. SEC-08. */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class AccessPolicyIT {

    private final TestApp app = TestApp.shared();

    private final Http api = app.http();

    @Test
    @DisplayName("SEC-08 when an access policy is supplied it guards every API route, before any work is done")
    void accessPolicySeamGuardsEveryRoute(CapturedOutput output) {
        try (TestApp guarded =
                TestApp.start(Map.of("loyalty.demo.customer-list", "true"), HeaderPrincipalPolicy.class)) {
            Http http = guarded.http();
            String alice = TestApp.unique("sec-alice");
            String deniedId = TestApp.unique("corr");
            String purchase = "{\"purchaseId\":\"" + TestApp.unique("o") + "\",\"amount\":60,\"currency\":\"USD\"}";

            assertThat(http.get("/api/v1/rewards").code()).isEqualTo("UNAUTHENTICATED");
            assertThat(http.get("/api/v1/customers/" + alice + "/balance").status())
                    .isEqualTo(401);
            assertThat(http.postJson("/api/v1/customers/" + alice + "/purchases", purchase)
                            .status())
                    .isEqualTo(401);
            assertThat(http.redeem(alice, "k1", "free-coffee").status()).isEqualTo(401);
            assertThat(http.history(alice, "activity").status()).isEqualTo(401);
            assertThat(http.get("/api/v1/customers").status()).isEqualTo(401);
            assertThat(http.get(
                                    "/api/v1/customers/" + alice + "/balance",
                                    "X-Test-Principal",
                                    "mallory",
                                    "X-Correlation-Id",
                                    deniedId)
                            .code())
                    .isEqualTo("FORBIDDEN");
            // A denial is a warning that names, by reference, the customer someone tried to reach.
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                JsonNode denial = Logs.only(Logs.ofRequest(output.getAll(), deniedId), "request_refused");
                assertThat(denial.path("log").path("level").asString()).isEqualTo("WARN");
                assertThat(denial.path("loyalty").path("error_code").asString()).isEqualTo("FORBIDDEN");
                assertThat(denial.path("loyalty").path("customer_ref").asString())
                        .isEqualTo(new CustomerRef(TestApp.CUSTOMER_REF_KEY).of(alice));
            });
            assertThat(http.postJson(
                                    "/api/v1/customers/" + alice + "/purchases",
                                    purchase,
                                    "X-Test-Principal",
                                    "mallory")
                            .status())
                    .isEqualTo(403);

            assertThat(http.postJson("/api/v1/customers/" + alice + "/purchases", purchase, "X-Test-Principal", alice)
                            .status())
                    .isEqualTo(201);
            assertThat(http.get("/api/v1/customers/" + alice + "/balance", "X-Test-Principal", alice)
                            .json()
                            .path("availablePoints")
                            .asLong())
                    .isEqualTo(60);
            assertThat(http.get("/api/v1/rewards", "X-Test-Principal", alice).status())
                    .isEqualTo(200);
            // A customer's history is theirs alone, like their balance.
            assertThat(http.get("/api/v1/customers/" + alice + "/activity", "X-Test-Principal", "mallory")
                            .status())
                    .isEqualTo(403);
            assertThat(http.get("/api/v1/customers/" + alice + "/activity", "X-Test-Principal", alice)
                            .json()
                            .path("items"))
                    .hasSize(1);
            // The list of customers belongs to no customer. The policy is told the route, so it can
            // keep the list from a caller who may still read the rewards.
            assertThat(http.get("/api/v1/customers", "X-Test-Principal", alice).code())
                    .isEqualTo("FORBIDDEN");
            assertThat(http.get("/api/v1/customers?limit=1", "X-Test-Principal", "auditor")
                            .status())
                    .isEqualTo(200);
            assertThat(http.get("/actuator/health").status()).isEqualTo(200);
        }
    }

    /** A stand-in for a real identity check: the caller's principal arrives in a header. */
    @Configuration(proxyBeanMethods = false)
    static class HeaderPrincipalPolicy {
        @Bean
        AccessPolicy headerPrincipalPolicy() {
            return request -> {
                String principal = request.headers().apply("X-Test-Principal");
                if (principal == null) {
                    throw new LoyaltyException(ErrorCode.UNAUTHENTICATED, "Authentication is required");
                }
                if (request.customerId() != null && !request.customerId().equals(principal)) {
                    throw new LoyaltyException(ErrorCode.FORBIDDEN, "Not permitted for this customer");
                }
                if ("/api/v1/customers".equals(request.route()) && !"auditor".equals(principal)) {
                    throw new LoyaltyException(ErrorCode.FORBIDDEN, "Not permitted to list customers");
                }
            };
        }
    }
}
