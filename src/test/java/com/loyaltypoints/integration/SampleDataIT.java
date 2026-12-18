package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.LoyaltyPointsApplication;
import com.loyaltypoints.support.Books;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.TestApp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * The sample-data job, run the way a deployment runs it: the application's own {@code seed}
 * profile, as its own process would be, against the same database the service uses.
 */
@Tag("integration")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SampleDataIT {

    private static final List<String> SAMPLE_CUSTOMERS =
            List.of("sample-ava", "sample-ben", "sample-cara", "sample-dev", "sample-eli");

    private final Http api = TestApp.shared().http();
    private final JdbcClient db = TestApp.ownerJdbc();

    private static void runJob(boolean sampleData) {
        new SpringApplicationBuilder(LoyaltyPointsApplication.class)
                .profiles("seed")
                .run(
                        "--loyalty.db.url=" + TestApp.jdbcUrl(),
                        "--loyalty.db.app-password=" + TestApp.APP_PASSWORD,
                        "--loyalty.program-file=" + TestApp.PROGRAM_FILE,
                        "--loyalty.demo.sample-data=" + sampleData)
                .close();
    }

    /** Everything stored for the sample customers, table by table. */
    private List<Long> rowsStored() {
        List<Long> counts = new ArrayList<>();
        for (String table :
                List.of("customer", "purchase", "point_grant", "redemption", "refund", "debt_entry", "ledger_entry")) {
            counts.add(db.sql("SELECT count(*) FROM " + table + " WHERE customer_id LIKE 'sample-%'")
                    .query(Long.class)
                    .single());
        }
        return counts;
    }

    private List<JsonNode> items(String customer, String view) {
        List<JsonNode> items = new ArrayList<>();
        api.history(customer, view).json().path("items").forEach(items::add);
        return items;
    }

    // First, while the database has never seen the job: only then does "nothing" prove anything.
    @Test
    @Order(1)
    @DisplayName(
            "AC-36 the sample-data job records nothing unless switched on; switched on, it records five customers through the service's own rules, and running it again changes nothing")
    void sampleCustomersAreRecordedOnceAndObeyTheRules() {
        runJob(false);
        assertThat(rowsStored()).containsOnly(0L);

        runJob(true);
        List<Long> afterFirstRun = rowsStored();
        runJob(true);

        assertThat(rowsStored()).isEqualTo(afterFirstRun);
        assertThat(afterFirstRun.get(0)).isEqualTo(5);
        assertThat(SAMPLE_CUSTOMERS).allSatisfy(customer -> Books.assertBalanced(db, customer));

        // Just joined: two small purchases, one coffee.
        assertThat(api.availablePoints("sample-ava")).isEqualTo(10);
        assertThat(api.tier("sample-ava").json().has("tier")).isFalse();
        // A regular: 759 points earned inside a year, 450 of them spent.
        assertThat(api.availablePoints("sample-ben")).isEqualTo(309);
        assertThat(api.tier("sample-ben").json().path("tier").asString()).isEqualTo("Silver");
        assertThat(items("sample-ben", "redemptions")).hasSize(2);
        // A big spender: the top tier, so nothing further to qualify for.
        assertThat(api.availablePoints("sample-cara")).isEqualTo(4790);
        assertThat(api.tier("sample-cara").json().path("tier").asString()).isEqualTo("Platinum");
        assertThat(api.tier("sample-cara").json().has("nextTier")).isFalse();
    }

    @Test
    @Order(2)
    @DisplayName(
            "AC-36 among the sample customers is one who owes points after a refund and one whose points expired a while ago, both made by setting the job's clock back and not by writing rows")
    void sampleCustomersIncludeDebtAndExpiry() {
        runJob(true);

        // Refunded after spending: 300 owed, 80 since repaid by a later purchase.
        JsonNode owing = api.balance("sample-dev").json();
        assertThat(owing.path("availablePoints").asLong()).isZero();
        assertThat(owing.path("debtPoints").asLong()).isEqualTo(220);
        assertThat(owing.path("netPoints").asLong()).isEqualTo(-220);
        assertThat(items("sample-dev", "debt"))
                .extracting(entry -> entry.path("type").asString() + " "
                        + entry.path("points").asLong())
                .containsExactly("REPAID -80", "OWED 300");
        assertThat(api.tier("sample-dev").json().path("qualifyingPoints").asLong())
                .isEqualTo(80);

        // 5,200 points earned over a year ago: 150 were spent in time and the rest expired.
        List<JsonNode> grants = items("sample-eli", "grants");
        assertThat(grants).extracting(grant -> grant.path("status").asString()).containsExactly("AVAILABLE", "EXPIRED");
        assertThat(grants.get(1).path("remainingPoints").asLong()).isEqualTo(5050);
        assertThat(grants.get(0).path("remainingPoints").asLong()).isEqualTo(150);
        assertThat(grants.get(0).path("refundedPoints").asLong()).isEqualTo(100);
        assertThat(api.availablePoints("sample-eli")).isEqualTo(150);
        // The old purchase has left the tier window, and the part refund counts against the new one.
        JsonNode tier = api.tier("sample-eli").json();
        assertThat(tier.has("tier")).isFalse();
        assertThat(tier.path("qualifyingPoints").asLong()).isEqualTo(200);
        // The activity reads in the order things happened, at the times they are supposed to have.
        assertThat(items("sample-eli", "activity"))
                .extracting(entry -> entry.path("type").asString())
                .containsExactly("REFUND", "REDEEM", "EARN", "REDEEM", "EARN");
    }
}
