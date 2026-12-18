package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.Logs;
import com.loyaltypoints.support.TestApp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * The read-only views, where they depend on something a black-box test cannot arrange: a
 * deployment setting, the clock, or a second configuration over the same data.
 */
@Tag("integration")
@ExtendWith(OutputCaptureExtension.class)
class HistoryViewsIT {

    private final TestApp app = TestApp.shared();
    private final Http api = app.http();

    private static List<JsonNode> items(Response page) {
        assertThat(page.status()).isEqualTo(200);
        List<JsonNode> items = new ArrayList<>();
        page.json().path("items").forEach(items::add);
        return items;
    }

    @Test
    @DisplayName(
            "AC-35 the list of customers is served only where the deployment switches it on, with a warning at startup; elsewhere the route answers as one that does not exist")
    void customerListIsOffUnlessSwitchedOn(CapturedOutput output) {
        String prefix = TestApp.unique("list");
        for (String suffix : List.of("-b", "-c", "-a")) {
            api.earn(prefix + suffix, TestApp.unique("order"), "5.00");
        }

        Response off = api.get("/api/v1/customers");
        Response offWithBadPaging = api.get("/api/v1/customers?limit=0");
        Response noSuchRoute = api.get("/api/v1/no-such-route");

        assertThat(off.status()).isEqualTo(404);
        assertThat(offWithBadPaging.status()).isEqualTo(404);
        for (String field : List.of("type", "title", "status", "detail", "code")) {
            assertThat(off.json().path(field))
                    .as(field)
                    .isEqualTo(noSuchRoute.json().path(field));
        }
        assertThat(output.getAll()).doesNotContain("customer list is ENABLED");

        try (TestApp listing = TestApp.start(Map.of("loyalty.demo.customer-list", "true"))) {
            Http on = listing.http();

            assertThat(Logs.events(output.getAll()))
                    .filteredOn(event -> event.path("message").asString("").contains("customer list is ENABLED"))
                    .singleElement()
                    .satisfies(warning -> assertThat(
                                    warning.path("log").path("level").asString())
                            .isEqualTo("WARN"));

            Response firstTwo = on.get("/api/v1/customers?limit=2&after=" + prefix);
            assertThat(items(firstTwo))
                    .extracting(customer -> customer.path("customerId").asString())
                    .containsExactly(prefix + "-a", prefix + "-b");
            assertThat(firstTwo.json().path("nextAfter").asString()).isEqualTo(prefix + "-b");
            assertThat(firstTwo.json().path("asOf").asString()).isNotBlank();
            assertThat(items(firstTwo)).allSatisfy(customer -> {
                assertThat(customer.path("createdAt").asString()).isNotBlank();
                // Only what identifies a customer: the lock counter stays inside.
                assertThat(customer.propertyNames()).containsExactlyInAnyOrder("customerId", "createdAt");
            });
            assertThat(items(on.get("/api/v1/customers?limit=1&after=" + prefix + "-b")))
                    .extracting(customer -> customer.path("customerId").asString())
                    .containsExactly(prefix + "-c");

            // Followed to the end, the pages are every customer there is, once each, in the database's order.
            List<String> listed = new ArrayList<>();
            String after = null;
            do {
                Response page = on.get("/api/v1/customers?limit=200" + (after == null ? "" : "&after=" + after));
                items(page)
                        .forEach(customer ->
                                listed.add(customer.path("customerId").asString()));
                after = page.json().path("nextAfter").asString(null);
            } while (after != null);
            assertThat(listed)
                    .containsExactlyElementsOf(TestApp.ownerJdbc()
                            .sql("SELECT customer_id FROM customer ORDER BY customer_id")
                            .query(String.class)
                            .list());

            Response badLimit = on.get("/api/v1/customers?limit=201");
            Response badCursor = on.get("/api/v1/customers?after=not%20an%20id");
            assertThat(badLimit.status()).isEqualTo(400);
            assertThat(badLimit.json().path("violations").path(0).path("field").asString())
                    .isEqualTo("limit");
            assertThat(badCursor.status()).isEqualTo(400);
            assertThat(badCursor.json().path("violations").path(0).path("field").asString())
                    .isEqualTo("after");
        }
    }

    @Test
    @DisplayName(
            "AC-32 a grant whose points expired unused is shown as EXPIRED with what was left in it, is not in the balance, and leaves no entry in the journal")
    void expiredGrantsAreShownAndNotCounted() {
        String customer = TestApp.unique("it-history");
        try {
            app.clock().set(Instant.parse("2025-06-10T09:00:00Z"));
            api.earn(customer, TestApp.unique("order"), "60.00");
            api.redeem(customer, "early", "free-coffee");
            app.clock().set(Instant.parse("2026-06-10T23:59:59.999999Z"));
            List<JsonNode> lastMoment = items(api.history(customer, "grants"));

            app.clock().set(Instant.parse("2026-06-11T00:00:00Z"));
            api.earn(customer, TestApp.unique("order"), "40.00");
            List<JsonNode> grants = items(api.history(customer, "grants"));
            List<JsonNode> journal = items(api.history(customer, "activity"));

            assertThat(lastMoment)
                    .singleElement()
                    .satisfies(
                            grant -> assertThat(grant.path("status").asString()).isEqualTo("AVAILABLE"));
            assertThat(grants)
                    .extracting(grant -> grant.path("status").asString())
                    .containsExactly("AVAILABLE", "EXPIRED");
            assertThat(grants.get(1).path("remainingPoints").asLong()).isEqualTo(10);
            assertThat(grants.get(1).path("redeemedPoints").asLong()).isEqualTo(50);
            assertThat(grants.get(1).path("expiresAt").asString()).isEqualTo("2026-06-11T00:00:00Z");
            assertThat(api.availablePoints(customer)).isEqualTo(40);
            // The journal still holds the 10 that expired: nothing is written when points lapse.
            assertThat(journal.stream()
                            .mapToLong(entry -> entry.path("points").asLong())
                            .sum())
                    .isEqualTo(50);
        } finally {
            app.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-17/AC-32 where expiry is recomputed under the current policy, the grants show the expiry in force, the one the balance uses, not the one stored")
    void grantsShowTheExpiryInForce() {
        String customer = TestApp.unique("it-history");
        api.earn(customer, TestApp.unique("order"), "60.00");
        JsonNode stored = items(api.history(customer, "grants")).get(0);

        try (TestApp retroactive = TestApp.start(Map.of(
                "loyalty.expiry.default-policy", "DAYS_365",
                "loyalty.expiry.policy-change-mode", "RETROACTIVE"))) {
            JsonNode recomputed =
                    items(retroactive.http().history(customer, "grants")).get(0);
            JsonNode balance = retroactive.http().balance(customer).json();

            Instant earnedAt = Instant.parse(stored.path("earnedAt").asString());
            assertThat(Instant.parse(recomputed.path("expiresAt").asString()))
                    .isEqualTo(earnedAt.plusSeconds(365L * 24 * 60 * 60))
                    .isNotEqualTo(Instant.parse(stored.path("expiresAt").asString()));
            assertThat(recomputed.path("expiresAt").asString())
                    .isEqualTo(balance.path("nextExpiry").path("expiresAt").asString());
            // What the customer was promised when the points were earned is still on the grant.
            assertThat(recomputed.path("expiryPolicy").path("code").asString()).isEqualTo("CALENDAR_12M_END_OF_DAY");
        }
    }
}
