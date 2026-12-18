package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Books;
import com.loyaltypoints.support.Concurrently;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.TestApp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Real PostgreSQL: what is actually stored, and what happens under retries, races and failures. */
@Tag("integration")
class LedgerPersistenceIT {

    private final TestApp app = TestApp.shared();
    private final Http api = app.http();
    private final JdbcClient db = TestApp.ownerJdbc();

    private long count(String table, String customerId) {
        return db.sql("SELECT count(*) FROM " + table + " WHERE customer_id = :c")
                .param("c", customerId)
                .query(Long.class)
                .single();
    }

    @Test
    @DisplayName("Migrations applied by the migrate job: every version succeeded and reference data is present")
    void schemaIsMigrated() {
        assertThat(db.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
                        .query(String.class)
                        .list())
                .containsExactly("1", "2");
        assertThat(db.sql("SELECT code FROM expiry_policy WHERE active ORDER BY code")
                        .query(String.class)
                        .list())
                .containsExactly("CALENDAR_12M_END_OF_DAY", "CALENDAR_12M_INSTANT", "DAYS_365");
        // The catalog is not in the migrations: the job applied it from the program's configuration.
        assertThat(db.sql("SELECT code FROM reward WHERE active ORDER BY code")
                        .query(String.class)
                        .list())
                .contains("free-coffee", "free-lunch", "tote-bag")
                .doesNotContain("retired-mug");
    }

    @Test
    @DisplayName(
            "AC-01 a purchase stores the exact amount, the rule used, a grant with its policy snapshot, and a ledger entry")
    void purchaseIsStoredForAudit() {
        String customer = TestApp.unique("it-audit");
        String purchase = TestApp.unique("order");

        assertThat(api.earn(customer, purchase, "50.99").status()).isEqualTo(201);

        Map<String, Object> row = db.sql("""
                SELECT p.amount_minor, p.currency, p.points_earned, p.earn_rule, p.occurred_at,
                       g.points, g.remaining_points, g.policy_code, g.policy_version, g.policy_zone,
                       g.month_end_rule, g.earned_at = p.recorded_at AS same_instant
                FROM purchase p JOIN point_grant g ON g.purchase_ref = p.id WHERE p.purchase_id = :id
                """).param("id", purchase).query().singleRow();
        assertThat(row.get("amount_minor")).isEqualTo(5099L);
        assertThat(row.get("currency").toString().trim()).isEqualTo("USD");
        assertThat(row.get("points_earned")).isEqualTo(50L);
        assertThat(row.get("earn_rule")).isEqualTo("FLOOR_PER_PURCHASE/1-per-USD/v1");
        assertThat(row.get("occurred_at")).isNull();
        assertThat(row.get("points")).isEqualTo(50L);
        assertThat(row.get("remaining_points")).isEqualTo(50L);
        assertThat(row.get("policy_code")).isEqualTo("CALENDAR_12M_END_OF_DAY");
        assertThat(row.get("policy_version")).isEqualTo(1);
        assertThat(row.get("policy_zone")).isEqualTo("UTC");
        assertThat(row.get("month_end_rule")).isEqualTo("CLAMP");
        assertThat(row.get("same_instant")).isEqualTo(true);
        assertThat(db.sql("SELECT entry_type || ':' || points FROM ledger_entry WHERE customer_id = :c")
                        .param("c", customer)
                        .query(String.class)
                        .list())
                .containsExactly("EARN:50");
    }

    @Test
    @DisplayName("AC-02 a purchase under one dollar is recorded but creates no grant and no ledger entry")
    void subDollarPurchaseEarnsNothing() {
        String customer = TestApp.unique("it-zero");
        assertThat(api.earn(customer, TestApp.unique("order"), "0.99")
                        .json()
                        .path("pointsEarned")
                        .asLong())
                .isZero();
        assertThat(count("purchase", customer)).isEqualTo(1);
        assertThat(count("point_grant", customer)).isZero();
        assertThat(count("ledger_entry", customer)).isZero();
    }

    @Test
    @DisplayName("AC-03 the same purchase sent 12 times at once is stored once and earns once")
    void concurrentDuplicatePurchasesEarnOnce() throws Exception {
        String customer = TestApp.unique("it-dup");
        String purchase = TestApp.unique("order");

        List<Response> responses = Concurrently.run(12, i -> api.earn(customer, purchase, "20.00"));

        assertThat(responses).extracting(Response::status).containsOnly(200, 201);
        assertThat(responses.stream().filter(r -> r.status() == 201)).hasSize(1);
        assertThat(count("purchase", customer)).isEqualTo(1);
        assertThat(count("point_grant", customer)).isEqualTo(1);
        assertThat(count("ledger_entry", customer)).isEqualTo(1);
        assertThat(api.availablePoints(customer)).isEqualTo(20);
    }

    @Test
    @DisplayName(
            "AC-13 sixteen simultaneous redemptions against points for exactly three: three succeed, none overspend")
    void concurrentRedemptionsNeverOverspend() throws Exception {
        String customer = TestApp.unique("it-race");
        api.earn(customer, TestApp.unique("order"), "100.00");
        api.earn(customer, TestApp.unique("order"), "50.00"); // 150 points = three free coffees

        List<Response> responses = Concurrently.run(16, i -> api.redeem(customer, "race-" + i, "free-coffee"));

        assertThat(responses.stream().filter(r -> r.status() == 201)).hasSize(3);
        assertThat(responses.stream().filter(r -> r.status() == 409 && r.code().equals("INSUFFICIENT_POINTS")))
                .hasSize(13);
        assertThat(api.availablePoints(customer)).isZero();
        assertThat(count("redemption", customer)).isEqualTo(3);
        assertThat(db.sql("SELECT min(remaining_points) FROM point_grant WHERE customer_id = :c")
                        .param("c", customer)
                        .query(Long.class)
                        .single())
                .isZero();
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName("AC-12 the same redemption sent 10 times at once with one key spends the points once")
    void concurrentRetriesOfOneRedemptionSpendOnce() throws Exception {
        String customer = TestApp.unique("it-retry");
        api.earn(customer, TestApp.unique("order"), "200.00");

        List<Response> responses = Concurrently.run(10, i -> api.redeem(customer, "same-key", "free-coffee"));

        assertThat(responses).extracting(Response::status).containsOnly(200, 201);
        assertThat(responses.stream().filter(r -> r.status() == 201)).hasSize(1);
        assertThat(responses.stream()
                        .map(r -> r.json().path("redemptionId").asLong())
                        .distinct())
                .hasSize(1);
        assertThat(api.availablePoints(customer)).isEqualTo(150);
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName("AC-20 a failure in the middle of recording a purchase leaves nothing behind")
    void failedPurchaseRollsBackCompletely() {
        String customer = TestApp.unique("it-rollback");
        db.sql("""
                CREATE OR REPLACE FUNCTION test_fail_ledger() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected failure secret-detail-41'; END $$
                """).update();
        db.sql("CREATE TRIGGER test_fail_ledger BEFORE INSERT ON ledger_entry FOR EACH ROW WHEN (NEW.customer_id = '"
                        + customer + "') EXECUTE FUNCTION test_fail_ledger()")
                .update();
        try {
            Response response = api.earn(customer, TestApp.unique("order"), "75.00");

            assertThat(response.status()).isEqualTo(500);
            assertThat(response.code()).isEqualTo("INTERNAL_ERROR");
            assertThat(response.body())
                    .doesNotContain("injected", "secret-detail-41", "SQL", "Exception", "ledger_entry");
            assertThat(count("customer", customer)).isZero();
            assertThat(count("purchase", customer)).isZero();
            assertThat(count("point_grant", customer)).isZero();
        } finally {
            db.sql("DROP TRIGGER test_fail_ledger ON ledger_entry").update();
            db.sql("DROP FUNCTION test_fail_ledger()").update();
        }
    }

    @Test
    @DisplayName("AC-20 a failure in the middle of a redemption leaves the balance and grants untouched")
    void failedRedemptionRollsBackCompletely() {
        String customer = TestApp.unique("it-rollback2");
        api.earn(customer, TestApp.unique("order"), "80.00");
        db.sql("""
                CREATE OR REPLACE FUNCTION test_fail_alloc() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected allocation failure'; END $$
                """).update();
        db.sql("CREATE TRIGGER test_fail_alloc BEFORE INSERT ON ledger_entry FOR EACH ROW WHEN (NEW.customer_id = '"
                        + customer + "' AND NEW.entry_type = 'REDEEM') EXECUTE FUNCTION test_fail_alloc()")
                .update();
        try {
            assertThat(api.redeem(customer, "k1", "free-coffee").status()).isEqualTo(500);
            assertThat(api.availablePoints(customer)).isEqualTo(80);
            assertThat(count("redemption", customer)).isZero();
        } finally {
            db.sql("DROP TRIGGER test_fail_alloc ON ledger_entry").update();
            db.sql("DROP FUNCTION test_fail_alloc()").update();
        }
        // The same key works once the fault is gone: the failed attempt left no trace.
        assertThat(api.redeem(customer, "k1", "free-coffee").status()).isEqualTo(201);
        assertThat(api.availablePoints(customer)).isEqualTo(30);
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName("AC-14 expiry is enforced by the read and by the redemption themselves; no background job exists")
    void expiryNeedsNoBackgroundJob() {
        String customer = TestApp.unique("it-expiry");
        try {
            app.clock().set(Instant.parse("2025-06-10T09:00:00Z"));
            api.earn(customer, TestApp.unique("order"), "60.00");

            app.clock().set(Instant.parse("2026-06-10T23:59:59.999999Z"));
            assertThat(api.availablePoints(customer)).isEqualTo(60);

            app.clock().set(Instant.parse("2026-06-11T00:00:00Z"));
            assertThat(api.availablePoints(customer)).isZero();
            assertThat(api.redeem(customer, "late", "free-coffee").code()).isEqualTo("INSUFFICIENT_POINTS");
            // Nothing rewrote the row: the points are simply no longer counted.
            assertThat(db.sql("SELECT remaining_points FROM point_grant WHERE customer_id = :c")
                            .param("c", customer)
                            .query(Long.class)
                            .single())
                    .isEqualTo(60);
        } finally {
            app.clock().reset();
        }
    }
}
