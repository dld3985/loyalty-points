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

/** Earning: what a purchase is worth, and what makes one acceptable. Criteria AC-01 to AC-06. */
@Tag("acceptance")
class EarningAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-01 GIVEN a purchase of 50.99 USD WHEN it is recorded THEN 50 points are earned and the amount and rule are kept")
    void ac01_earnOnePointPerDollarRoundedDown() {
        String customer = unique("alice");
        String purchase = unique("order");

        Response response = api.earn(customer, purchase, "50.99");

        assertThat(response.status()).isEqualTo(201);
        JsonNode body = response.json();
        assertThat(body.path("pointsEarned").asLong()).isEqualTo(50);
        assertThat(body.path("amount").decimalValue()).isEqualByComparingTo("50.99");
        assertThat(body.path("currency").asString()).isEqualTo("USD");
        assertThat(body.path("earnRule").asString()).isEqualTo("FLOOR_PER_PURCHASE/1-per-USD/v1");
        assertThat(body.path("purchaseId").asString()).isEqualTo(purchase);
        assertThat(body.path("replayed").asBoolean()).isFalse();
        assertThat(api.availablePoints(customer)).isEqualTo(50);
    }

    @Test
    @DisplayName("AC-02 GIVEN purchases of 0.99 and 1.00 WHEN recorded THEN they earn 0 and 1 points")
    void ac02_roundingBoundaries() {
        String customer = unique("alice");

        Response underOneDollar = api.earn(customer, unique("order"), "0.99");
        Response exactlyOneDollar = api.earn(customer, unique("order"), "1.00");

        assertThat(underOneDollar.status()).isEqualTo(201);
        assertThat(underOneDollar.json().path("pointsEarned").asLong()).isZero();
        assertThat(underOneDollar.json().has("expiresAt")).isFalse();
        assertThat(exactlyOneDollar.json().path("pointsEarned").asLong()).isEqualTo(1);
        assertThat(api.availablePoints(customer)).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "AC-03 GIVEN a recorded purchase WHEN the same request is retried THEN the original result is returned and no more points are earned")
    void ac03_retriedPurchaseDoesNotEarnTwice() {
        String customer = unique("alice");
        String purchase = unique("order");
        Response first = api.earn(customer, purchase, "40.00");

        Response retry = api.earn(customer, purchase, "40.00");

        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.json().path("replayed").asBoolean()).isTrue();
        assertThat(retry.json().path("pointsEarned").asLong()).isEqualTo(40);
        assertThat(retry.json().path("recordedAt").asString())
                .isEqualTo(first.json().path("recordedAt").asString());
        assertThat(retry.json().path("expiresAt").asString())
                .isEqualTo(first.json().path("expiresAt").asString());
        assertThat(api.availablePoints(customer)).isEqualTo(40);
    }

    @Test
    @DisplayName(
            "AC-04 GIVEN a recorded purchase WHEN its id is reused with a different amount or customer THEN 409 PURCHASE_CONFLICT and nothing changes")
    void ac04_purchaseIdReusedWithDifferentContent() {
        String customer = unique("alice");
        String purchase = unique("order");
        api.earn(customer, purchase, "40.00");

        Response differentAmount = api.earn(customer, purchase, "400.00");
        Response differentCustomer = api.earn(unique("mallory"), purchase, "40.00");

        assertThat(differentAmount.status()).isEqualTo(409);
        assertThat(differentAmount.code()).isEqualTo("PURCHASE_CONFLICT");
        assertThat(differentCustomer.status()).isEqualTo(409);
        assertThat(api.availablePoints(customer)).isEqualTo(40);
    }

    @Test
    @DisplayName(
            "AC-05 GIVEN a deployment configured for USD WHEN a purchase arrives in EUR THEN 422 CURRENCY_NOT_SUPPORTED")
    void ac05_otherCurrencyRefused() {
        String customer = unique("alice");

        Response response = api.postJson(
                "/api/v1/customers/" + customer + "/purchases",
                "{\"purchaseId\":\"" + unique("order") + "\",\"amount\":10.00,\"currency\":\"EUR\"}");

        assertThat(response.status()).isEqualTo(422);
        assertThat(response.code()).isEqualTo("CURRENCY_NOT_SUPPORTED");
        assertThat(api.balance(customer).status()).isEqualTo(404);
    }

    @Test
    @DisplayName(
            "AC-06 GIVEN invalid input WHEN a purchase is submitted THEN 400 with a stable code and the offending field")
    void ac06_invalidInputRefused() {
        String path = "/api/v1/customers/" + unique("alice") + "/purchases";

        Response negative = api.postJson(path, "{\"purchaseId\":\"o-1\",\"amount\":-5,\"currency\":\"USD\"}");
        Response tooPrecise = api.postJson(path, "{\"purchaseId\":\"o-1\",\"amount\":1.001,\"currency\":\"USD\"}");
        Response missingAmount = api.postJson(path, "{\"purchaseId\":\"o-1\",\"currency\":\"USD\"}");
        Response badPurchaseId = api.postJson(path, "{\"purchaseId\":\"o 1\",\"amount\":5,\"currency\":\"USD\"}");
        Response future = api.postJson(
                path,
                "{\"purchaseId\":\"o-1\",\"amount\":5,\"currency\":\"USD\",\"occurredAt\":\"2999-01-01T00:00:00Z\"}");
        Response malformed = api.postJson(path, "{\"purchaseId\":");
        Response wrongType = api.postJson(path, "{\"purchaseId\":\"o-1\",\"amount\":\"lots\",\"currency\":\"USD\"}");
        Response badCustomer = api.postJson(
                "/api/v1/customers/bad%20id/purchases", "{\"purchaseId\":\"o-1\",\"amount\":5,\"currency\":\"USD\"}");

        for (Response response : new Response[] {negative, tooPrecise, missingAmount}) {
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
            assertThat(response.json().path("violations").get(0).path("field").asString())
                    .isEqualTo("amount");
        }
        assertThat(badPurchaseId.json().path("violations").get(0).path("field").asString())
                .isEqualTo("purchaseId");
        assertThat(future.json().path("violations").get(0).path("field").asString())
                .isEqualTo("occurredAt");
        assertThat(badCustomer.json().path("violations").get(0).path("field").asString())
                .isEqualTo("customerId");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(malformed.code()).isEqualTo("MALFORMED_REQUEST");
        assertThat(wrongType.code()).isEqualTo("MALFORMED_REQUEST");
    }
}
