package com.loyaltypoints.acceptance;

import static com.loyaltypoints.acceptance.AcceptanceTarget.unique;
import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Reading the balance and the catalog, and spending points. Criteria AC-07 to AC-12, and the whole journey.
 */
@Tag("acceptance")
class BalanceAndRedemptionAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-07 GIVEN several purchases WHEN the balance is read THEN it is the sum of points earned; an unknown customer is 404")
    void ac07_balance() {
        String customer = unique("alice");
        api.earn(customer, unique("order"), "25.50");
        api.earn(customer, unique("order"), "74.75");

        Response balance = api.balance(customer);

        assertThat(balance.status()).isEqualTo(200);
        assertThat(balance.json().path("customerId").asString()).isEqualTo(customer);
        assertThat(balance.json().path("availablePoints").asLong()).isEqualTo(99);
        assertThat(balance.json().has("asOf")).isTrue();
        Response unknown = api.balance(unique("nobody"));
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.code()).isEqualTo("CUSTOMER_NOT_FOUND");
    }

    @Test
    @DisplayName(
            "AC-08 WHEN the catalog is listed THEN active rewards are returned with their cost and discontinued ones are not")
    void ac08_catalog() {
        Response response = api.get("/api/v1/rewards");

        assertThat(response.status()).isEqualTo(200);
        JsonNode rewards = response.json().path("items");
        assertThat(rewards.isArray()).isTrue();
        java.util.Map<String, Long> costs = new java.util.HashMap<>();
        rewards.forEach(
                r -> costs.put(r.path("code").asString(), r.path("costPoints").asLong()));
        assertThat(costs)
                .containsEntry("free-coffee", 50L)
                .containsEntry("free-lunch", 150L)
                .containsEntry("tote-bag", 300L)
                .doesNotContainKey("retired-mug");
    }

    @Test
    @DisplayName("AC-09 GIVEN 120 points WHEN a 50-point reward is redeemed THEN 201 and the balance is 70")
    void ac09_redeem() {
        String customer = unique("alice");
        api.earn(customer, unique("order"), "120.00");

        Response response = api.redeem(customer, unique("key"), "free-coffee");

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.json().path("rewardCode").asString()).isEqualTo("free-coffee");
        assertThat(response.json().path("pointsSpent").asLong()).isEqualTo(50);
        assertThat(response.json().path("availablePoints").asLong()).isEqualTo(70);
        assertThat(api.availablePoints(customer)).isEqualTo(70);
    }

    @Test
    @DisplayName(
            "AC-10 GIVEN 49 points WHEN a 50-point reward is requested THEN 409 INSUFFICIENT_POINTS with both numbers and the balance is unchanged")
    void ac10_insufficientPoints() {
        String customer = unique("alice");
        api.earn(customer, unique("order"), "49.99");

        Response response = api.redeem(customer, unique("key"), "free-coffee");

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.code()).isEqualTo("INSUFFICIENT_POINTS");
        assertThat(response.json().path("availablePoints").asLong()).isEqualTo(49);
        assertThat(response.json().path("requiredPoints").asLong()).isEqualTo(50);
        assertThat(api.availablePoints(customer)).isEqualTo(49);
    }

    @Test
    @DisplayName(
            "AC-11 WHEN the reward is unknown, discontinued, or the customer is unknown THEN 404 / 409 / 404 with distinct codes")
    void ac11_missingRewardOrCustomer() {
        String customer = unique("alice");
        api.earn(customer, unique("order"), "500.00");

        Response unknownReward = api.redeem(customer, unique("key"), "no-such-reward");
        Response discontinued = api.redeem(customer, unique("key"), "retired-mug");
        Response unknownCustomer = api.redeem(unique("nobody"), unique("key"), "free-coffee");

        assertThat(unknownReward.status()).isEqualTo(404);
        assertThat(unknownReward.code()).isEqualTo("REWARD_NOT_FOUND");
        assertThat(discontinued.status()).isEqualTo(409);
        assertThat(discontinued.code()).isEqualTo("REWARD_UNAVAILABLE");
        assertThat(unknownCustomer.status()).isEqualTo(404);
        assertThat(unknownCustomer.code()).isEqualTo("CUSTOMER_NOT_FOUND");
        assertThat(api.availablePoints(customer)).isEqualTo(500);
    }

    @Test
    @DisplayName(
            "AC-12 GIVEN a redemption WHEN it is retried with the same Idempotency-Key THEN points are spent once; a different reward under that key is 409; no key is 400")
    void ac12_redemptionIdempotency() {
        String customer = unique("alice");
        api.earn(customer, unique("order"), "400.00");
        String key = unique("key");
        Response first = api.redeem(customer, key, "free-coffee");

        Response retry = api.redeem(customer, key, "free-coffee");
        Response conflicting = api.redeem(customer, key, "free-lunch");
        Response noKey =
                api.postJson("/api/v1/customers/" + customer + "/redemptions", "{\"rewardCode\":\"free-coffee\"}");

        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.json().path("replayed").asBoolean()).isTrue();
        assertThat(retry.json().path("redemptionId").asLong())
                .isEqualTo(first.json().path("redemptionId").asLong());
        assertThat(conflicting.status()).isEqualTo(409);
        assertThat(conflicting.code()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT");
        assertThat(noKey.status()).isEqualTo(400);
        assertThat(noKey.code()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        assertThat(api.availablePoints(customer)).isEqualTo(350);
    }

    @Test
    @DisplayName("The whole customer journey: purchase, earn, check balance, redeem, check balance")
    void fullJourney() {
        String customer = unique("journey");
        assertThat(api.earn(customer, unique("order"), "64.20").status()).isEqualTo(201);
        assertThat(api.earn(customer, unique("order"), "99.99").status()).isEqualTo(201);
        assertThat(api.availablePoints(customer)).isEqualTo(163);
        assertThat(api.redeem(customer, unique("key"), "free-lunch").status()).isEqualTo(201);
        assertThat(api.availablePoints(customer)).isEqualTo(13);
        assertThat(api.redeem(customer, unique("key"), "free-coffee").code()).isEqualTo("INSUFFICIENT_POINTS");
    }
}
