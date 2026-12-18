package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.Logs;
import com.loyaltypoints.support.TestApp;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Real PostgreSQL made slow or unavailable: what the caller is told, what the operator is told, and recovery. */
@Tag("integration")
@ExtendWith(OutputCaptureExtension.class)
class DatabaseFailureIT {

    private final TestApp app = TestApp.shared();
    private final Http api = app.http();

    @Test
    @DisplayName(
            "AC-22 a request that cannot get the customer's lock in time is told to retry, stores nothing, and its retry succeeds")
    void busyDatabaseIsARetryableRefusal(CapturedOutput output) throws Exception {
        String customer = TestApp.unique("it-busy");
        String blockedOrder = TestApp.unique("order");
        String correlationId = TestApp.unique("corr");
        api.earn(customer, TestApp.unique("order"), "10.00");

        Response blocked;
        try (Connection holder =
                DriverManager.getConnection(TestApp.jdbcUrl(), "loyalty_owner", TestApp.OWNER_PASSWORD)) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock =
                    holder.prepareStatement("SELECT 1 FROM customer WHERE customer_id = ? FOR UPDATE")) {
                lock.setString(1, customer);
                lock.execute();
            }
            // Waits for the row lock until the application role's lock_timeout (5 s) gives up.
            blocked = api.earn(customer, blockedOrder, "20.00", "X-Correlation-Id", correlationId);
            holder.rollback();
        }

        assertThat(blocked.status()).isEqualTo(503);
        assertThat(blocked.code()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(blocked.header("Retry-After")).isEqualTo(TestApp.RETRY_AFTER_SECONDS);
        assertThat(blocked.json().path("correlationId").asString()).isEqualTo(correlationId);
        assertThat(blocked.body()).doesNotContain("lock", "SQL", "55P03", "customer");
        assertThat(api.availablePoints(customer)).isEqualTo(10);
        assertThat(api.earn(customer, blockedOrder, "20.00").status()).isEqualTo(201);
        assertThat(api.availablePoints(customer)).isEqualTo(30);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode failure = Logs.only(Logs.ofRequest(output.getAll(), correlationId), "request_failed");
            // Contention is expected to pass, so it warns rather than pages.
            assertThat(failure.path("log").path("level").asString()).isEqualTo("WARN");
            assertThat(failure.path("loyalty").path("error_code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(failure.path("loyalty").path("error_cause").asString()).isEqualTo("database_busy");
            assertThat(failure.path("loyalty").path("db_sqlstate").asString()).isEqualTo("55P03");
        });
    }

    @Test
    @DisplayName(
            "AC-22 when the database refuses every connection the caller is told to retry, the outage is logged as an error, and service resumes without a restart")
    void unreachableDatabaseIsReportedAndRecoveredFrom(CapturedOutput output) {
        JdbcClient superuser = TestApp.superuserJdbc();
        String customer = TestApp.unique("it-down");
        api.earn(customer, TestApp.unique("order"), "10.00");

        // An outage shows itself two ways. First, connections already in the pool die in use.
        // Then, once those are used up, the pool cannot open a new one and gives up after its
        // 5 s timeout. Requests are sent until the second has been seen as well.
        List<String> correlationIds = new ArrayList<>();
        List<Response> down = new ArrayList<>();
        boolean poolTimedOut = false;
        superuser.sql("ALTER ROLE loyalty_app NOLOGIN").update();
        try {
            superuser
                    .sql("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename = 'loyalty_app'")
                    .query(Boolean.class)
                    .list();
            for (int attempt = 0; attempt < 20 && !poolTimedOut; attempt++) {
                String correlationId = TestApp.unique("corr");
                long started = System.nanoTime();
                down.add(api.get("/api/v1/customers/" + customer + "/balance", "X-Correlation-Id", correlationId));
                correlationIds.add(correlationId);
                poolTimedOut = Duration.ofNanos(System.nanoTime() - started).toSeconds() >= 4;
            }
        } finally {
            superuser.sql("ALTER ROLE loyalty_app LOGIN").update();
        }

        assertThat(poolTimedOut)
                .as("a request waited out the pool's connection timeout")
                .isTrue();
        assertThat(down).allSatisfy(response -> {
            assertThat(response.status()).isEqualTo(503);
            assertThat(response.code()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(response.header("Retry-After")).isEqualTo(TestApp.RETRY_AFTER_SECONDS);
            assertThat(response.json().path("correlationId").asString()).isIn(correlationIds);
            assertThat(response.body()).doesNotContain("Hikari", "SQL", "postgres", "jdbc", "loyalty_app", "Exception");
        });
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(api.balance(customer).status()).isEqualTo(200));
        assertThat(api.availablePoints(customer)).isEqualTo(10);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            for (String correlationId : correlationIds) {
                JsonNode failure = Logs.only(Logs.ofRequest(output.getAll(), correlationId), "request_failed");
                assertThat(failure.path("log").path("level").asString()).isEqualTo("ERROR");
                assertThat(failure.path("loyalty").path("error_code").asString())
                        .isEqualTo("SERVICE_UNAVAILABLE");
                assertThat(failure.path("loyalty").path("error_cause").asString())
                        .isEqualTo("database_unreachable");
                assertThat(failure.path("http").path("route").asString())
                        .isEqualTo("/api/v1/customers/{customerId}/balance");
            }
        });
        assertThat(output.getAll()).doesNotContain(customer, TestApp.APP_PASSWORD);
    }
}
