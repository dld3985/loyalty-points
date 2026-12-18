package com.loyaltypoints.acceptance;

import static com.loyaltypoints.acceptance.AcceptanceTarget.unique;
import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Reading back what is recorded for a customer. Criteria AC-32 to AC-34. */
@Tag("acceptance")
class HistoryAT {

    private final Http api = AcceptanceTarget.http();

    /** The seven views of one customer's history, by the last part of their route. */
    private static final List<String> HISTORY_VIEWS =
            List.of("purchases", "grants", "redemptions", "refunds", "debt", "ledger", "activity");

    /** A customer who earned, spent, was refunded into debt and then earned their way out of it. */
    private record Story(
            String customer,
            String first,
            String small,
            String second,
            String third,
            String key,
            String refundId,
            long redemptionId) {}

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    private List<JsonNode> history(String customer, String viewAndQuery) {
        Response page = api.history(customer, viewAndQuery);
        assertThat(page.status()).as(viewAndQuery).isEqualTo(200);
        assertThat(page.json().path("customerId").asString()).isEqualTo(customer);
        assertThat(page.json().path("asOf").asString()).isNotBlank();
        List<JsonNode> items = new ArrayList<>();
        page.json().path("items").forEach(items::add);
        return items;
    }

    private static long sumOfPoints(List<JsonNode> entries) {
        return entries.stream()
                .mapToLong(entry -> entry.path("points").asLong())
                .sum();
    }

    /**
     * 100 points earned and 50 of them spent; a purchase too small to earn anything; 30 more
     * points; then the first purchase refunded in full, which takes back its 50 unspent points
     * and the 30 others and leaves 20 owed; then 100 more earned, 20 of which pay the debt.
     */
    private Story story() {
        Story story = new Story(
                unique("alice"),
                unique("order"),
                unique("order"),
                unique("order"),
                unique("order"),
                unique("key"),
                unique("refund"),
                0);
        api.earn(story.customer(), story.first(), "100.00");
        api.earn(story.customer(), story.small(), "0.50");
        long redemptionId = api.redeem(story.customer(), story.key(), "free-coffee")
                .json()
                .path("redemptionId")
                .asLong();
        api.earn(story.customer(), story.second(), "30.00");
        api.refund(story.customer(), story.first(), story.refundId(), "100.00");
        api.earn(story.customer(), story.third(), "100.00");
        return new Story(
                story.customer(),
                story.first(),
                story.small(),
                story.second(),
                story.third(),
                story.key(),
                story.refundId(),
                redemptionId);
    }

    @Test
    @DisplayName(
            "AC-32 GIVEN a customer who has earned, spent, been refunded and repaid a debt WHEN the purchases and the grants of points are read THEN they show what was recorded, newest first, and every grant's points are accounted for")
    void ac32_historyShowsWhatIsHeldAndWhereTheRestWent() {
        Story story = story();
        String customer = story.customer();

        List<JsonNode> purchases = history(customer, "purchases");
        List<JsonNode> grants = history(customer, "grants");

        assertThat(purchases)
                .extracting(p -> p.path("purchaseId").asString())
                .containsExactly(story.third(), story.second(), story.small(), story.first());
        assertThat(purchases.get(2).path("pointsEarned").asLong()).isZero();
        assertThat(purchases.get(3).path("amount").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(purchases.get(3).path("refundedAmount").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(purchases.get(3).path("pointsReversed").asLong()).isEqualTo(100);
        assertThat(purchases.get(0).path("refundedAmount").decimalValue()).isEqualByComparingTo("0");

        // A purchase that earned nothing has no grant. Each grant says where the points not in it went.
        assertThat(grants)
                .extracting(grant -> grant.path("purchaseId").asString())
                .containsExactly(story.third(), story.second(), story.first());
        assertThat(grants)
                .extracting(grant -> grant.path("status").asString())
                .containsExactly("AVAILABLE", "USED_UP", "USED_UP");
        assertThat(grants)
                .extracting(grant -> grant.path("remainingPoints").asLong())
                .containsExactly(80L, 0L, 0L);
        assertThat(grants.get(0).path("debtRepaidPoints").asLong()).isEqualTo(20);
        assertThat(grants.get(1).path("refundedPoints").asLong()).isEqualTo(30);
        assertThat(grants.get(2).path("redeemedPoints").asLong()).isEqualTo(50);
        assertThat(grants.get(2).path("refundedPoints").asLong()).isEqualTo(50);
        assertThat(grants).allSatisfy(grant -> {
            assertThat(grant.path("points").asLong())
                    .isEqualTo(grant.path("remainingPoints").asLong()
                            + grant.path("redeemedPoints").asLong()
                            + grant.path("refundedPoints").asLong()
                            + grant.path("debtRepaidPoints").asLong());
            assertThat(grant.path("expiresAt").asString()).isNotBlank();
            assertThat(grant.path("expiryPolicy").path("code").asString()).isNotBlank();
        });
        assertThat(api.availablePoints(customer)).isEqualTo(80);

        // A customer who does not exist has no history to show, in any of the views.
        String nobody = unique("nobody");
        assertThat(HISTORY_VIEWS).allSatisfy(view -> {
            assertThat(api.history(nobody, view).status()).as(view).isEqualTo(404);
            assertThat(api.history(nobody, view).code()).as(view).isEqualTo("CUSTOMER_NOT_FOUND");
            assertThat(api.history("not%20an%20id", view).code()).as(view).isEqualTo("VALIDATION_FAILED");
        });
    }

    @Test
    @DisplayName(
            "AC-32 GIVEN the same customer WHEN the redemptions, refunds, debt and journal are read THEN each shows what it took from which grant, and the debt and the journal add up to the balance")
    void ac32_historyShowsWhatWasSpentReversedAndOwed() {
        Story story = story();
        String customer = story.customer();
        List<JsonNode> grants = history(customer, "grants");
        long thirdGrant = grants.get(0).path("grantId").asLong();
        long secondGrant = grants.get(1).path("grantId").asLong();
        long firstGrant = grants.get(2).path("grantId").asLong();

        List<JsonNode> redemptions = history(customer, "redemptions");
        List<JsonNode> refunds = history(customer, "refunds");
        List<JsonNode> debt = history(customer, "debt");
        List<JsonNode> ledger = history(customer, "ledger");
        JsonNode balance = api.balance(customer).json();

        assertThat(redemptions).singleElement().satisfies(redemption -> {
            assertThat(redemption.path("redemptionId").asLong()).isEqualTo(story.redemptionId());
            assertThat(redemption.path("rewardCode").asString()).isEqualTo("free-coffee");
            assertThat(redemption.path("pointsSpent").asLong()).isEqualTo(50);
            assertThat(redemption.path("idempotencyKey").asString()).isEqualTo(story.key());
            assertThat(redemption.path("allocations")).singleElement().satisfies(taken -> {
                assertThat(taken.path("grantId").asLong()).isEqualTo(firstGrant);
                assertThat(taken.path("points").asLong()).isEqualTo(50);
            });
        });
        assertThat(refunds).singleElement().satisfies(refund -> {
            assertThat(refund.path("refundId").asString()).isEqualTo(story.refundId());
            assertThat(refund.path("purchaseId").asString()).isEqualTo(story.first());
            assertThat(refund.path("amount").decimalValue()).isEqualByComparingTo("100.00");
            assertThat(refund.path("pointsReversed").asLong()).isEqualTo(100);
            assertThat(refund.path("breakdown").path("fromThisPurchase").asLong())
                    .isEqualTo(50);
            assertThat(refund.path("breakdown").path("fromOtherPoints").asLong())
                    .isEqualTo(30);
            assertThat(refund.path("breakdown").path("addedToDebt").asLong()).isEqualTo(20);
            assertThat(refund.path("allocations"))
                    .extracting(taken -> taken.path("grantId").asLong() + ":"
                            + taken.path("points").asLong())
                    .containsExactlyInAnyOrder(firstGrant + ":50", secondGrant + ":30");
        });

        // What paid the debt, then what was owed; together they are what is owed now.
        assertThat(debt).extracting(entry -> entry.path("type").asString()).containsExactly("REPAID", "OWED");
        assertThat(debt.get(0).path("points").asLong()).isEqualTo(-20);
        assertThat(debt.get(0).path("purchaseId").asString()).isEqualTo(story.third());
        assertThat(debt.get(0).path("grantId").asLong()).isEqualTo(thirdGrant);
        assertThat(debt.get(1).path("points").asLong()).isEqualTo(20);
        assertThat(debt.get(1).path("refundId").asString()).isEqualTo(story.refundId());
        assertThat(sumOfPoints(debt))
                .isEqualTo(balance.path("debtPoints").asLong())
                .isZero();

        assertThat(ledger)
                .extracting(entry -> entry.path("type").asString())
                .containsExactly("EARN", "REFUND", "EARN", "REDEEM", "EARN");
        assertThat(ledger)
                .extracting(entry -> entry.path("points").asLong())
                .containsExactly(100L, -100L, 30L, -50L, 100L);
        assertThat(ledger.get(0).path("purchaseId").asString()).isEqualTo(story.third());
        assertThat(ledger.get(1).path("refundId").asString()).isEqualTo(story.refundId());
        assertThat(ledger.get(1).path("purchaseId").asString()).isEqualTo(story.first());
        assertThat(ledger.get(3).path("redemptionId").asLong()).isEqualTo(story.redemptionId());
        assertThat(sumOfPoints(ledger))
                .isEqualTo(balance.path("netPoints").asLong())
                .isEqualTo(80);
    }

    @Test
    @DisplayName(
            "AC-33 GIVEN a purchase, a redemption and a refund WHEN the activity is read THEN each change to the customer's points is there, newest first, with what caused it")
    void ac33_activityExplainsEveryChange() {
        String customer = unique("alice");
        String order = unique("order");
        String refundId = unique("refund");
        api.earn(customer, order, "620.00");
        long redemptionId = api.redeem(customer, unique("key"), "tote-bag")
                .json()
                .path("redemptionId")
                .asLong();
        api.refund(customer, order, refundId, "620.00");

        List<JsonNode> activity = history(customer, "activity");

        assertThat(activity)
                .extracting(entry -> entry.path("type").asString())
                .containsExactly("REFUND", "REDEEM", "EARN");
        assertThat(activity)
                .extracting(entry -> entry.path("description").asString())
                .containsExactly(
                        "Refund " + refundId + " of 620.00 USD on purchase " + order + " reversed 620 points",
                        "Spent 300 points on Tote bag (tote-bag)",
                        "Earned 620 points on purchase " + order + " (620.00 USD)");
        JsonNode refunded = activity.get(0);
        assertThat(refunded.path("points").asLong()).isEqualTo(-620);
        assertThat(refunded.path("refund").path("refundId").asString()).isEqualTo(refundId);
        assertThat(refunded.path("refund").path("amount").decimalValue()).isEqualByComparingTo("620.00");
        assertThat(refunded.path("purchase").path("purchaseId").asString()).isEqualTo(order);
        assertThat(refunded.has("redemption")).isFalse();
        JsonNode spent = activity.get(1);
        assertThat(spent.path("points").asLong()).isEqualTo(-300);
        assertThat(spent.path("redemption").path("redemptionId").asLong()).isEqualTo(redemptionId);
        assertThat(spent.path("redemption").path("rewardName").asString()).isEqualTo("Tote bag");
        assertThat(spent.has("purchase")).isFalse();
        JsonNode earned = activity.get(2);
        assertThat(earned.path("points").asLong()).isEqualTo(620);
        assertThat(earned.path("purchase").path("amount").decimalValue()).isEqualByComparingTo("620.00");
        assertThat(earned.path("createdAt").asString()).isNotBlank();
        // The same entries as the journal, and they add up to what the customer has less what they owe.
        assertThat(activity)
                .extracting(entry -> entry.path("entryId").asLong())
                .containsExactlyElementsOf(history(customer, "ledger").stream()
                        .map(entry -> entry.path("entryId").asLong())
                        .toList());
        assertThat(sumOfPoints(activity))
                .isEqualTo(api.balance(customer).json().path("netPoints").asLong())
                .isEqualTo(-300);
    }

    @Test
    @DisplayName(
            "AC-34 GIVEN more records than fit on a page WHEN the pages are followed THEN every record is listed once, newest first, unmoved by what is recorded meanwhile; a page size or cursor out of range is 400")
    void ac34_historyIsPaged() {
        String customer = unique("alice");
        List<String> orders = new ArrayList<>();
        for (int n = 1; n <= 5; n++) {
            orders.add(0, unique("order"));
            api.earn(customer, orders.get(0), n + ".00");
        }

        Response firstPage = api.history(customer, "purchases?limit=2");
        api.earn(customer, unique("order"), "6.00");
        long afterFirst = firstPage.json().path("nextBefore").asLong();
        Response secondPage = api.history(customer, "purchases?limit=2&before=" + afterFirst);
        long afterSecond = secondPage.json().path("nextBefore").asLong();
        Response lastPage = api.history(customer, "purchases?limit=2&before=" + afterSecond);

        List<String> listed = new ArrayList<>();
        for (Response page : List.of(firstPage, secondPage, lastPage)) {
            assertThat(page.status()).isEqualTo(200);
            page.json()
                    .path("items")
                    .forEach(item -> listed.add(item.path("purchaseId").asString()));
        }
        assertThat(listed).containsExactlyElementsOf(orders);
        assertThat(firstPage.json().path("items")).hasSize(2);
        assertThat(lastPage.json().path("items")).hasSize(1);
        assertThat(lastPage.json().has("nextBefore")).isFalse();
        // Without a size, everything up to 50 comes back at once, and nothing says there is more.
        Response whole = api.history(customer, "purchases");
        assertThat(whole.json().path("items")).hasSize(6);
        assertThat(whole.json().has("nextBefore")).isFalse();
        assertThat(api.history(customer, "ledger?limit=200").status()).isEqualTo(200);

        assertThat(List.of("limit=0", "limit=201", "limit=ten", "limit=", "limit=2&limit=3"))
                .allSatisfy(query -> {
                    Response refused = api.history(customer, "ledger?" + query);
                    assertThat(refused.status()).as(query).isEqualTo(400);
                    assertThat(refused.code()).as(query).isEqualTo("VALIDATION_FAILED");
                    assertThat(refused.json()
                                    .path("violations")
                                    .path(0)
                                    .path("field")
                                    .asString())
                            .as(query)
                            .isEqualTo("limit");
                });
        // A query string the server cannot parse at all is the caller's mistake, not a server fault.
        Response unparseable = api.history(customer, "ledger?=&before=10");
        assertThat(unparseable.status()).isEqualTo(400);
        assertThat(unparseable.code()).isEqualTo("MALFORMED_REQUEST");
        assertThat(List.of("before=0", "before=latest", "before=-1")).allSatisfy(query -> {
            Response refused = api.history(customer, "ledger?" + query);
            assertThat(refused.status()).as(query).isEqualTo(400);
            assertThat(refused.json().path("violations").path(0).path("field").asString())
                    .as(query)
                    .isEqualTo("before");
        });
    }
}
