package com.loyaltypoints.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.loyaltypoints.api.http.CustomerRef;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.Logs;
import com.loyaltypoints.support.TestApp;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** What reaches the log, and what is kept out of it. SEC-05 and SEC-11. */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneIT {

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
            "SEC-05 logs are structured and correlated, name the customer only by a keyed reference, and contain no secrets or customer ids")
    void logsAreStructuredAndClean(CapturedOutput output) {
        String customer = TestApp.unique("sec-log-customer");
        String customerRef = new CustomerRef(TestApp.CUSTOMER_REF_KEY).of(customer);
        String earned = TestApp.unique("corr");
        String read = TestApp.unique("corr");
        String refused = TestApp.unique("corr");

        api.earn(customer, TestApp.unique("order"), "12.00", "X-Correlation-Id", earned);
        api.get("/api/v1/customers/" + customer + "/balance", "X-Correlation-Id", read);
        api.redeem(customer, "k1", "free-lunch", "X-Correlation-Id", refused);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode access = Logs.access(Logs.ofRequest(output.getAll(), read));
            assertThat(access.has("@timestamp")).isTrue();
            assertThat(access.path("service").path("name").asString()).isEqualTo("loyalty-points");
            assertThat(access.path("service").path("environment").asString()).isEqualTo("unspecified");
            assertThat(access.path("http").path("route").asString())
                    .isEqualTo("/api/v1/customers/{customerId}/balance");
            assertThat(access.path("http").path("response").path("status_code").asInt())
                    .isEqualTo(200);
            assertThat(access.path("loyalty").path("customer_ref").asString()).isEqualTo(customerRef);
            assertThat(access.path("loyalty").has("error_code")).isFalse();

            JsonNode purchase = Logs.only(Logs.ofRequest(output.getAll(), earned), "purchase_recorded");
            assertThat(purchase.path("loyalty").path("customer_ref").asString()).isEqualTo(customerRef);

            // A refusal is one event that can be acted on by itself, and the access line names its code.
            List<JsonNode> refusal = Logs.ofRequest(output.getAll(), refused);
            JsonNode problem = Logs.only(refusal, "request_refused");
            assertThat(problem.path("log").path("level").asString()).isEqualTo("INFO");
            assertThat(problem.path("loyalty").path("error_code").asString()).isEqualTo("INSUFFICIENT_POINTS");
            assertThat(problem.path("loyalty").path("customer_ref").asString()).isEqualTo(customerRef);
            assertThat(problem.path("http").path("request").path("method").asString())
                    .isEqualTo("POST");
            assertThat(problem.path("http").path("route").asString())
                    .isEqualTo("/api/v1/customers/{customerId}/redemptions");
            assertThat(problem.path("http").path("response").path("status_code").asInt())
                    .isEqualTo(409);
            assertThat(problem.has("error"))
                    .as("a refusal carries no stack trace")
                    .isFalse();
            assertThat(Logs.access(refusal).path("loyalty").path("error_code").asString())
                    .isEqualTo("INSUFFICIENT_POINTS");
        });
        String logs = output.getAll();
        assertThat(logs).doesNotContain(customer);
        assertThat(logs)
                .doesNotContain(
                        TestApp.APP_PASSWORD,
                        TestApp.OWNER_PASSWORD,
                        TestApp.SUPERUSER_PASSWORD,
                        TestApp.CUSTOMER_REF_KEY);
    }

    @Test
    @DisplayName(
            "SEC-11 a database error is logged with what an operator needs and without the row values PostgreSQL attaches to it")
    void databaseErrorDetailStaysOutOfLogsAndResponses(CapturedOutput output) {
        JdbcClient db = TestApp.ownerJdbc();
        String customer = TestApp.unique("sec-detail");
        String correlationId = TestApp.unique("corr");
        // What PostgreSQL does on a constraint violation: the offending row's values go in the error detail.
        db.sql("""
                CREATE OR REPLACE FUNCTION test_fail_with_detail() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN
                    RAISE EXCEPTION 'injected constraint failure'
                        USING ERRCODE = '23514', DETAIL = 'Failing row contains (' || NEW.customer_id || ').';
                END $$
                """).update();
        db.sql("CREATE TRIGGER test_fail_with_detail BEFORE INSERT ON ledger_entry FOR EACH ROW "
                        + "WHEN (NEW.customer_id = '"
                        + customer + "') EXECUTE FUNCTION test_fail_with_detail()")
                .update();
        try {
            Response response = api.earn(customer, TestApp.unique("order"), "75.00", "X-Correlation-Id", correlationId);

            assertThat(response.status()).isEqualTo(500);
            assertThat(response.code()).isEqualTo("INTERNAL_ERROR");
            assertThat(response.body()).doesNotContain(INTERNALS).doesNotContain("injected", "23514", "ledger_entry");
        } finally {
            db.sql("DROP TRIGGER test_fail_with_detail ON ledger_entry").update();
            db.sql("DROP FUNCTION test_fail_with_detail()").update();
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode failure = Logs.only(Logs.ofRequest(output.getAll(), correlationId), "request_failed");
            assertThat(failure.path("log").path("level").asString()).isEqualTo("ERROR");
            assertThat(failure.path("loyalty").path("error_code").asString()).isEqualTo("INTERNAL_ERROR");
            assertThat(failure.path("loyalty").path("db_sqlstate").asString()).isEqualTo("23514");
            assertThat(failure.path("loyalty").path("customer_ref").asString())
                    .isEqualTo(new CustomerRef(TestApp.CUSTOMER_REF_KEY).of(customer));
            assertThat(failure.path("http").path("route").asString())
                    .isEqualTo("/api/v1/customers/{customerId}/purchases");
            assertThat(failure.path("error").path("stack_trace").asString()).contains("injected constraint failure");
        });
        assertThat(output.getAll()).doesNotContain(customer);
    }

    @Test
    @DisplayName("SEC-05 a refusal the framework raises is recorded once, by the service, at the level of a refusal")
    void aRefusalRaisedByTheFrameworkIsLoggedOnce(CapturedOutput output) {
        String correlationId = TestApp.unique("corr");

        String answer = api.raw("DELETE /api/v1/rewards HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                + "X-Correlation-Id: " + correlationId + "\r\n\r\n");

        assertThat(answer).startsWith("HTTP/1.1 405");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            List<JsonNode> events = Logs.ofRequest(output.getAll(), correlationId);
            assertThat(events)
                    .extracting(event -> event.path("log").path("logger").asString())
                    .containsExactlyInAnyOrder("com.loyaltypoints.problem", "com.loyaltypoints.access");
            JsonNode refusal = Logs.only(events, "request_refused");
            assertThat(refusal.path("log").path("level").asString()).isEqualTo("INFO");
            assertThat(refusal.path("loyalty").path("error_code").asString()).isEqualTo("METHOD_NOT_ALLOWED");
        });
    }
}
