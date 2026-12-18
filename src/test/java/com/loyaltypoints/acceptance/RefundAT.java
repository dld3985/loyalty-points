package com.loyaltypoints.acceptance;

import static com.loyaltypoints.acceptance.AcceptanceTarget.unique;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Refunds: taking points back, and the debt left when they were already spent. Criteria AC-24 to AC-28.
 */
@Tag("acceptance")
class RefundAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-24 GIVEN a purchase whose points are unspent WHEN it is refunded in full THEN its points are taken back, nothing is owed, and the balance reports no debt")
    void ac24_fullRefundTakesThePointsBack() {
        String customer = unique("alice");
        String order = unique("order");
        api.earn(customer, order, "80.00");
        api.earn(customer, unique("order"), "20.00");

        Response refund = api.refund(customer, order, unique("refund"), "80.00");

        assertThat(refund.status()).isEqualTo(201);
        JsonNode body = refund.json();
        assertThat(body.path("pointsReversed").asLong()).isEqualTo(80);
        assertThat(body.path("breakdown").path("fromThisPurchase").asLong()).isEqualTo(80);
        assertThat(body.path("breakdown").path("fromOtherPoints").asLong()).isZero();
        assertThat(body.path("breakdown").path("addedToDebt").asLong()).isZero();
        assertThat(body.path("refundedTotal").decimalValue()).isEqualByComparingTo("80.00");
        assertThat(body.path("availablePoints").asLong()).isEqualTo(20);
        JsonNode balance = api.balance(customer).json();
        assertThat(balance.path("availablePoints").asLong()).isEqualTo(20);
        assertThat(balance.path("debtPoints").asLong()).isZero();
        assertThat(balance.path("netPoints").asLong()).isEqualTo(20);
    }

    @Test
    @DisplayName(
            "AC-25 GIVEN a 50.99 purchase WHEN it is refunded in parts THEN each part reverses only what the remaining amount no longer earns, and a refund beyond what is left is 409 REFUND_EXCEEDS_PURCHASE")
    void ac25_partialRefundsRecomputeOnWhatIsLeft() {
        String customer = unique("alice");
        String order = unique("order");
        api.earn(customer, order, "50.99");

        Response cents = api.refund(customer, order, unique("refund"), "0.99");
        Response dollar = api.refund(customer, order, unique("refund"), "1.00");
        Response tooMuch = api.refund(customer, order, unique("refund"), "49.01");
        Response rest = api.refund(customer, order, unique("refund"), "49.00");

        assertThat(cents.json().path("pointsReversed").asLong()).isZero();
        assertThat(dollar.json().path("pointsReversed").asLong()).isEqualTo(1);
        assertThat(dollar.json().path("refundedTotal").decimalValue()).isEqualByComparingTo("1.99");
        assertThat(tooMuch.status()).isEqualTo(409);
        assertThat(tooMuch.code()).isEqualTo("REFUND_EXCEEDS_PURCHASE");
        assertThat(tooMuch.json().path("refundableAmount").decimalValue()).isEqualByComparingTo("49.00");
        assertThat(rest.status()).isEqualTo(201);
        assertThat(rest.json().path("pointsReversed").asLong()).isEqualTo(49);
        assertThat(api.availablePoints(customer)).isZero();
    }

    @Test
    @DisplayName(
            "AC-26 GIVEN a purchase whose points were spent WHEN it is refunded THEN other points are taken first, the rest becomes debt, nothing can be redeemed, and later earnings pay the debt before they can be spent")
    void ac26_refundOfSpentPointsBecomesDebtThatEarningsRepay() {
        String customer = unique("alice");
        String spent = unique("order");
        api.earn(customer, spent, "100.00");
        api.redeem(customer, unique("key"), "free-coffee");
        api.redeem(customer, unique("key"), "free-coffee");
        api.earn(customer, unique("order"), "30.00");

        Response refund = api.refund(customer, spent, unique("refund"), "100.00");

        JsonNode breakdown = refund.json().path("breakdown");
        assertThat(refund.json().path("pointsReversed").asLong()).isEqualTo(100);
        assertThat(breakdown.path("fromThisPurchase").asLong()).isZero();
        assertThat(breakdown.path("fromOtherPoints").asLong()).isEqualTo(30);
        assertThat(breakdown.path("addedToDebt").asLong()).isEqualTo(70);
        JsonNode owing = api.balance(customer).json();
        assertThat(owing.path("availablePoints").asLong()).isZero();
        assertThat(owing.path("debtPoints").asLong()).isEqualTo(70);
        assertThat(owing.path("netPoints").asLong()).isEqualTo(-70);
        assertThat(api.redeem(customer, unique("key"), "free-coffee").code()).isEqualTo("INSUFFICIENT_POINTS");

        Response earning = api.earn(customer, unique("order"), "100.00");

        assertThat(earning.json().path("pointsEarned").asLong()).isEqualTo(100);
        assertThat(earning.json().path("pointsAppliedToDebt").asLong()).isEqualTo(70);
        JsonNode cleared = api.balance(customer).json();
        assertThat(cleared.path("availablePoints").asLong()).isEqualTo(30);
        assertThat(cleared.path("debtPoints").asLong()).isZero();
    }

    @Test
    @DisplayName(
            "AC-27 GIVEN a purchase whose points expired unused WHEN it is refunded THEN nothing is owed and the customer's other points are untouched")
    void ac27_refundOfExpiredPointsOwesNothing() {
        assumeFalse(AcceptanceTarget.external(), "needs a controllable clock");
        String customer = unique("alice");
        String old = unique("order");
        AcceptanceTarget.clock().set(Instant.parse("2025-01-10T10:00:00Z"));
        api.earn(customer, old, "60.00");
        AcceptanceTarget.clock().set(Instant.parse("2026-02-01T10:00:00Z"));
        api.earn(customer, unique("order"), "40.00");

        Response refund = api.refund(customer, old, unique("refund"), "60.00");

        JsonNode breakdown = refund.json().path("breakdown");
        assertThat(refund.json().path("pointsReversed").asLong()).isEqualTo(60);
        assertThat(breakdown.path("alreadyExpired").asLong()).isEqualTo(60);
        assertThat(breakdown.path("fromOtherPoints").asLong()).isZero();
        assertThat(breakdown.path("addedToDebt").asLong()).isZero();
        assertThat(api.balance(customer).json().path("debtPoints").asLong()).isZero();
        assertThat(api.availablePoints(customer)).isEqualTo(40);
    }

    @Test
    @DisplayName(
            "AC-28 GIVEN a refund WHEN it is retried THEN nothing more is reversed; its id reused for a different refund is 409; an unknown or another customer's purchase is 404")
    void ac28_refundIdempotencyAndOwnership() {
        String customer = unique("alice");
        String other = unique("bob");
        String order = unique("order");
        String refundId = unique("refund");
        api.earn(customer, order, "90.00");
        api.earn(other, unique("order"), "10.00");
        Response first = api.refund(customer, order, refundId, "40.00");

        Response retry = api.refund(customer, order, refundId, "40.00");
        Response differentAmount = api.refund(customer, order, refundId, "41.00");
        Response unknownPurchase = api.refund(customer, unique("order"), unique("refund"), "1.00");
        Response someoneElses = api.refund(other, order, unique("refund"), "1.00");
        Response unknownCustomer = api.refund(unique("nobody"), order, unique("refund"), "1.00");
        Response wrongCurrency = api.postJson(
                "/api/v1/customers/" + customer + "/purchases/" + order + "/refunds",
                "{\"refundId\":\"" + unique("refund") + "\",\"amount\":1.00,\"currency\":\"EUR\"}");
        Response noAmount = api.postJson(
                "/api/v1/customers/" + customer + "/purchases/" + order + "/refunds",
                "{\"refundId\":\"" + unique("refund") + "\",\"currency\":\"USD\"}");

        assertThat(first.status()).isEqualTo(201);
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.json().path("replayed").asBoolean()).isTrue();
        assertThat(retry.json().path("pointsReversed").asLong()).isEqualTo(40);
        assertThat(differentAmount.status()).isEqualTo(409);
        assertThat(differentAmount.code()).isEqualTo("REFUND_CONFLICT");
        assertThat(unknownPurchase.status()).isEqualTo(404);
        assertThat(unknownPurchase.code()).isEqualTo("PURCHASE_NOT_FOUND");
        assertThat(someoneElses.code()).isEqualTo("PURCHASE_NOT_FOUND");
        assertThat(unknownCustomer.code()).isEqualTo("CUSTOMER_NOT_FOUND");
        assertThat(wrongCurrency.status()).isEqualTo(422);
        assertThat(wrongCurrency.code()).isEqualTo("CURRENCY_NOT_SUPPORTED");
        assertThat(noAmount.status()).isEqualTo(400);
        assertThat(noAmount.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(api.availablePoints(customer)).isEqualTo(50);
        assertThat(api.availablePoints(other)).isEqualTo(10);
    }
}
