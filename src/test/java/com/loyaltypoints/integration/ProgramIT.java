package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.TestApp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The service runs whatever program it is given. These tests give it programs other than the
 * example one, changing nothing but the program file, and check that no name, number or
 * reward of the example survives.
 */
@Tag("integration")
class ProgramIT {

    private static final String COFFEE_SHOP = "src/test/resources/programs/coffee-shop.yaml";

    private final Http api = TestApp.shared().http();

    private static List<String> named(JsonNode items, String field) {
        List<String> names = new ArrayList<>();
        items.forEach(item -> names.add(item.path(field).asString()));
        return names;
    }

    @Test
    @DisplayName(
            "AC-37 the service says what its program is: the name, currency, earn rate, expiry and tiers it was configured with")
    void theProgramDescribesItself() {
        JsonNode program = api.get("/api/v1/program").json();

        assertThat(program.path("name").asString()).isEqualTo("Example Rewards");
        assertThat(program.path("currency").asString()).isEqualTo("USD");
        assertThat(program.path("earning").path("pointsPerUnit").asLong()).isEqualTo(1);
        assertThat(program.path("earning").path("rule").asString()).isEqualTo("FLOOR_PER_PURCHASE/1-per-USD/v1");
        assertThat(program.path("expiry").path("policy").asString()).isEqualTo("CALENDAR_12M_END_OF_DAY");
        assertThat(program.path("tiers").path("windowMonths").asInt()).isEqualTo(12);
        assertThat(named(program.path("tiers").path("levels"), "name")).containsExactly("Silver", "Gold", "Platinum");
        assertThat(named(program.path("tiers").path("levels"), "minimumPoints")).containsExactly("500", "2000", "5000");
    }

    @Test
    @DisplayName(
            "AC-37 another company's program runs on the same service with only its program file changed: its own tier names, a tier every customer holds, its own earn rate and window")
    void anotherCompanysProgram() {
        try (TestApp shop = TestApp.start(Map.of("loyalty.program-file", COFFEE_SHOP))) {
            Http http = shop.http();
            String newcomer = TestApp.unique("shop");
            String regular = TestApp.unique("shop");

            JsonNode firstPurchase =
                    http.earn(newcomer, TestApp.unique("order"), "1.99").json();
            http.earn(regular, TestApp.unique("order"), "15.00");
            JsonNode program = http.get("/api/v1/program").json();
            JsonNode starting = http.tier(newcomer).json();
            JsonNode top = http.tier(regular).json();

            assertThat(program.path("name").asString()).isEqualTo("Bean Counter Stars");
            assertThat(program.path("tiers").path("windowMonths").asInt()).isEqualTo(6);
            assertThat(named(program.path("tiers").path("levels"), "name"))
                    .containsExactly("Regular", "Barista's friend");
            // Ten points for each whole unit, still rounded down per purchase.
            assertThat(firstPurchase.path("pointsEarned").asLong()).isEqualTo(10);
            assertThat(firstPurchase.path("earnRule").asString()).isEqualTo("FLOOR_PER_PURCHASE/10-per-USD/v1");
            assertThat(starting.path("tier").asString()).isEqualTo("Regular");
            assertThat(starting.path("nextTier").path("tier").asString()).isEqualTo("Barista's friend");
            assertThat(starting.path("nextTier").path("pointsNeeded").asLong()).isEqualTo(90);
            assertThat(top.path("tier").asString()).isEqualTo("Barista's friend");
            assertThat(top.has("nextTier")).isFalse();
            assertThat(http.get("/api/v1/program").body() + starting + top)
                    .doesNotContain("Silver", "Gold", "Platinum");
        }
    }

    @Test
    @DisplayName(
            "AC-37 the service as shipped, given no program file, runs a program with no tiers: a customer has no tier and none to reach, whatever they earn")
    void aProgramWithoutTiers() {
        try (TestApp bare = TestApp.start(Map.of("loyalty.program-file", "no-such-directory/program.yaml"))) {
            Http http = bare.http();
            String customer = TestApp.unique("bare");
            http.earn(customer, TestApp.unique("order"), "9000.00");

            JsonNode program = http.get("/api/v1/program").json();
            JsonNode tier = http.tier(customer).json();

            assertThat(program.path("name").asString()).isEqualTo("Loyalty program");
            assertThat(program.path("tiers").path("levels")).isEmpty();
            assertThat(tier.path("qualifyingPoints").asLong()).isEqualTo(9000);
            assertThat(tier.has("tier")).isFalse();
            assertThat(tier.has("nextTier")).isFalse();
        }
    }

    @Test
    @DisplayName(
            "AC-38 the reward catalog is the program's: the migration job adds what the program lists and retires what it dropped, keeping it for the redemptions that name it")
    void theCatalogFollowsTheProgram() {
        String customer = TestApp.unique("catalog");
        api.earn(customer, TestApp.unique("order"), "1000.00");
        assertThat(api.redeem(customer, "before-the-change", "tote-bag").status())
                .isEqualTo(201);

        try {
            TestApp.migrate(COFFEE_SHOP);

            assertThat(named(api.get("/api/v1/rewards").json().path("items"), "code"))
                    .containsExactly("free-coffee", "gift-card");
            assertThat(api.redeem(customer, "dropped", "tote-bag").code()).isEqualTo("REWARD_UNAVAILABLE");
            assertThat(api.redeem(customer, "added", "gift-card").status()).isEqualTo(201);
            // The dropped reward is still there for the redemption already made to name.
            assertThat(named(api.history(customer, "activity").json().path("items"), "description"))
                    .contains("Spent 300 points on Tote bag (tote-bag)", "Spent 400 points on Gift card (gift-card)");
        } finally {
            TestApp.migrate(TestApp.PROGRAM_FILE);
        }

        assertThat(named(api.get("/api/v1/rewards").json().path("items"), "code"))
                .containsExactly("free-coffee", "free-lunch", "tote-bag");
        assertThat(TestApp.ownerJdbc()
                        .sql("SELECT active FROM reward WHERE code = 'gift-card'")
                        .query(Boolean.class)
                        .single())
                .isFalse();
    }
}
