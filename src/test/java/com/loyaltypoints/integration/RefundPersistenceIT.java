package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Books;
import com.loyaltypoints.support.Concurrently;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.TestApp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Real PostgreSQL: what refunds and debt actually store, and what happens when they race. */
@Tag("integration")
class RefundPersistenceIT {

    private final TestApp app = TestApp.shared();
    private final Http api = app.http();
    private final JdbcClient db = TestApp.ownerJdbc();

    @Test
    @DisplayName(
            "AC-26 after refunds, debt and repayment every grant is explained by its allocations and the signed journal equals points held less points owed")
    void refundsDebtAndRepaymentStayConsistent() {
        String customer = TestApp.unique("it-refund");
        String spent = TestApp.unique("order");
        String partial = TestApp.unique("order");
        api.earn(customer, spent, "100.00");
        api.redeem(customer, "k1", "free-coffee");
        api.redeem(customer, "k2", "free-coffee");
        api.earn(customer, partial, "30.00");

        assertThat(api.refund(customer, partial, TestApp.unique("refund"), "10.50")
                        .status())
                .isEqualTo(201);
        Response owing = api.refund(customer, spent, TestApp.unique("refund"), "100.00");
        Books.assertBalanced(db, customer);
        Response repaying = api.earn(customer, TestApp.unique("order"), "100.00");

        // 30.00 - 10.50 = 19.50 earns 19, so 11 were reversed and 19 were left to take for the spent purchase.
        assertThat(owing.json().path("breakdown").path("fromOtherPoints").asLong())
                .isEqualTo(19);
        assertThat(owing.json().path("breakdown").path("addedToDebt").asLong()).isEqualTo(81);
        assertThat(repaying.json().path("pointsAppliedToDebt").asLong()).isEqualTo(81);
        assertThat(api.availablePoints(customer)).isEqualTo(19);
        assertThat(db.sql("SELECT entry_type || ':' || points FROM ledger_entry WHERE customer_id = :c ORDER BY id")
                        .param("c", customer)
                        .query(String.class)
                        .list())
                .containsExactly(
                        "EARN:100", "REDEEM:-50", "REDEEM:-50", "EARN:30", "REFUND:-11", "REFUND:-100", "EARN:100");
        assertThat(db.sql("SELECT points FROM debt_entry WHERE customer_id = :c ORDER BY id")
                        .param("c", customer)
                        .query(Long.class)
                        .list())
                .containsExactly(81L, -81L);
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName("AC-28 the same refund sent 8 times at once is stored once and reverses once")
    void concurrentDuplicateRefundsApplyOnce() throws Exception {
        String customer = TestApp.unique("it-refund-dup");
        String order = TestApp.unique("order");
        String refund = TestApp.unique("refund");
        api.earn(customer, order, "80.00");

        List<Response> responses = Concurrently.run(8, i -> api.refund(customer, order, refund, "25.00"));

        assertThat(responses).extracting(Response::status).containsOnly(200, 201);
        assertThat(responses.stream().filter(r -> r.status() == 201)).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM refund WHERE customer_id = :c")
                        .param("c", customer)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
        assertThat(api.availablePoints(customer)).isEqualTo(55);
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName(
            "AC-25 ten different refunds of 30.00 racing against a 100.00 purchase: three are accepted and the purchase is never refunded beyond its amount")
    void concurrentRefundsNeverExceedThePurchase() throws Exception {
        String customer = TestApp.unique("it-refund-race");
        String order = TestApp.unique("order");
        api.earn(customer, order, "100.00");

        List<Response> responses =
                Concurrently.run(10, i -> api.refund(customer, order, "race-" + order + "-" + i, "30.00"));

        assertThat(responses.stream().filter(r -> r.status() == 201)).hasSize(3);
        assertThat(responses.stream().filter(r -> r.status() == 409 && r.code().equals("REFUND_EXCEEDS_PURCHASE")))
                .hasSize(7);
        assertThat(db.sql("SELECT sum(amount_minor) FROM refund WHERE customer_id = :c")
                        .param("c", customer)
                        .query(Long.class)
                        .single())
                .isEqualTo(9_000);
        // 10.00 is left of the purchase, which earns 10.
        assertThat(api.availablePoints(customer)).isEqualTo(10);
        Books.assertBalanced(db, customer);
    }

    @Test
    @DisplayName(
            "A balance read while a refund turns available points into debt shows the moment before or the moment after, never points both available and owed")
    void aBalanceReadDuringARefundSeesOneMoment() throws Exception {
        String customer = TestApp.unique("it-read-race");
        api.earn(customer, TestApp.unique("order"), "0.50");
        AtomicBoolean writing = new AtomicBoolean(true);
        AtomicInteger reads = new AtomicInteger();
        List<String> neverExisted = Collections.synchronizedList(new ArrayList<>());
        ExecutorService readers = Executors.newFixedThreadPool(4);
        try {
            for (int reader = 0; reader < 4; reader++) {
                readers.submit(() -> {
                    while (writing.get()) {
                        JsonNode balance = api.balance(customer).json();
                        reads.incrementAndGet();
                        if (balance.path("availablePoints").asLong() > 0
                                && balance.path("debtPoints").asLong() > 0) {
                            neverExisted.add(balance.toString());
                        }
                    }
                });
            }
            // After every one of these the customer has points available or points owed, never both:
            // 100 available; 50 available; nothing available and 50 owed; nothing of either.
            for (int cycle = 0; cycle < 60; cycle++) {
                String order = TestApp.unique("order");
                api.earn(customer, order, "100.00");
                api.redeem(customer, "race-" + cycle, "free-coffee");
                api.refund(customer, order, TestApp.unique("refund"), "100.00");
                api.earn(customer, TestApp.unique("order"), "50.00");
            }
        } finally {
            writing.set(false);
            readers.shutdown();
            assertThat(readers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(reads.get()).isGreaterThan(200);
        assertThat(neverExisted).isEmpty();
        Books.assertBalanced(db, customer);
    }
}
