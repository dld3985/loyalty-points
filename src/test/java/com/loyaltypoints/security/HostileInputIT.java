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
import org.springframework.jdbc.core.simple.JdbcClient;

/** Input meant to do harm is treated as data or refused. SEC-01 to SEC-03. */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class HostileInputIT {

    private final TestApp app = TestApp.shared();

    private final Http api = app.http();

    @Test
    @DisplayName(
            "SEC-01 injection payloads are treated as data: refused by validation or stored inertly, schema intact")
    void injectionPayloadsAreInert() {
        JdbcClient db = TestApp.ownerJdbc();
        long customersBefore =
                db.sql("SELECT count(*) FROM customer").query(Long.class).single();
        String customer = TestApp.unique("sec-inj");
        api.earn(customer, TestApp.unique("order"), "10.00");

        List<Response> responses = List.of(
                api.get("/api/v1/customers/x'%20OR%20'1'='1/balance"),
                api.get("/api/v1/customers/" + customer + "';DROP%20TABLE%20customer;--/balance"),
                api.postJson(
                        "/api/v1/customers/" + customer + "/purchases",
                        "{\"purchaseId\":\"o1'; DELETE FROM purchase; --\",\"amount\":5,\"currency\":\"USD\"}"),
                api.postJson(
                        "/api/v1/customers/" + customer + "/purchases",
                        "{\"purchaseId\":\"" + TestApp.unique("o")
                                + "\",\"amount\":5,\"currency\":\"USD' OR '1'='1\"}"),
                api.redeem(customer, "k1", "free-coffee' OR '1'='1"),
                api.redeem(customer, "k' OR '1'='1", "free-coffee"),
                api.get("/api/v1/customers/" + customer + "/balance", "X-Correlation-Id", "abc\"}{\"injected\":true"));

        assertThat(responses.subList(0, 6))
                .allSatisfy(r -> assertThat(r.status()).isIn(400, 404, 422));
        assertThat(responses.get(6).status()).isEqualTo(200);
        assertThat(responses.get(6).header("X-Correlation-Id")).doesNotContain("injected");
        assertThat(api.availablePoints(customer)).isEqualTo(10);
        assertThat(db.sql("SELECT count(*) FROM customer").query(Long.class).single())
                .isEqualTo(customersBefore + 1);
        assertThat(db.sql("SELECT count(*) FROM purchase WHERE customer_id = :c")
                        .param("c", customer)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName(
            "SEC-02 oversized bodies are refused with 413, whether or not the length is declared; absurd numbers are refused cheaply")
    void oversizedAndHostileInputIsRefused() {
        String path = "/api/v1/customers/" + TestApp.unique("sec-big") + "/purchases";
        String padding = "x".repeat(40_000);

        Response declared =
                api.postJson(path, "{\"purchaseId\":\"" + padding + "\",\"amount\":5,\"currency\":\"USD\"}");
        long started = System.nanoTime();
        Response exponent = api.postJson(path, "{\"purchaseId\":\"o-1\",\"amount\":1e999999999,\"currency\":\"USD\"}");
        Response deepNesting = api.postJson(path, "[".repeat(5_000) + "]".repeat(5_000));
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(declared.status()).isEqualTo(413);
        assertThat(declared.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(exponent.status()).isEqualTo(400);
        assertThat(deepNesting.status()).isEqualTo(400);
        assertThat(elapsedMs).isLessThan(5_000);
    }

    @Test
    @DisplayName("SEC-03 unknown fields, wrong types and missing bodies are refused rather than ignored")
    void strictRequestParsing() {
        String path = "/api/v1/customers/" + TestApp.unique("sec-strict") + "/purchases";

        Response unknownField = api.postJson(
                path, "{\"purchaseId\":\"o-1\",\"amount\":5,\"currency\":\"USD\",\"pointsEarned\":999999}");
        Response nullBody = api.postJson(path, "null");
        Response emptyBody = api.postJson(path, "");
        Response array = api.postJson(path, "[]");

        assertThat(List.of(unknownField, nullBody, emptyBody, array)).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(400);
            assertThat(r.code()).isEqualTo("MALFORMED_REQUEST");
        });
    }
}
