package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EARLIER;
import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.POLICY;
import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static com.loyaltypoints.service.ServiceFixture.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.repository.CustomerRepository.CustomerRow;
import com.loyaltypoints.repository.HistoryRepository.DebtRow;
import com.loyaltypoints.repository.HistoryRepository.GrantHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.JournalRow;
import com.loyaltypoints.repository.HistoryRepository.PurchaseHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.RedemptionHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.TakenRow;
import com.loyaltypoints.service.History.ActivityView;
import com.loyaltypoints.service.History.CustomerPage;
import com.loyaltypoints.service.History.CustomerView;
import com.loyaltypoints.service.History.DebtChange;
import com.loyaltypoints.service.History.DebtView;
import com.loyaltypoints.service.History.GrantStatus;
import com.loyaltypoints.service.History.GrantView;
import com.loyaltypoints.service.History.Page;
import com.loyaltypoints.service.History.PurchaseView;
import com.loyaltypoints.service.History.RedemptionView;
import com.loyaltypoints.service.Results.AllocationView;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** How the stored records become the views a caller reads, with the database stood in for. */
class HistoryServiceTest {

    private static final long NEWEST = Long.MAX_VALUE;

    private final ServiceFixture db = new ServiceFixture();
    private final HistoryService service = historyOver(db);

    private static HistoryService historyOver(ServiceFixture db) {
        db.customerExists("alice");
        return new HistoryService(db.customers, db.history, db.currency, db.rules, db.properties, db.time);
    }

    private static GrantHistoryRow grantRow(long id, long remainingPoints, Instant expiresAt) {
        return new GrantHistoryRow(
                id, "order-" + id, 50, remainingPoints, EARLIER, expiresAt, POLICY.code(), 1, "UTC", "CLAMP", 0, 0, 0);
    }

    private static PurchaseHistoryRow purchaseRow(long id) {
        return new PurchaseHistoryRow(id, "order-" + id, 5000, "USD", null, EARLIER, 50, "rule", 0, 0);
    }

    @Test
    @DisplayName("A grant is available, used up, or expired from the instant its expiry arrives")
    void grantsAreMarkedAvailableUsedUpOrExpired() {
        when(db.history.grants("alice", NEWEST, 51))
                .thenReturn(List.of(grantRow(3, 20, EXPIRES), grantRow(2, 0, EXPIRES), grantRow(1, 5, NOW)));

        Page<GrantView> page = service.grants("alice", null, null);

        assertThat(page.items())
                .extracting(GrantView::grantId, GrantView::status)
                .containsExactly(
                        tuple(3L, GrantStatus.AVAILABLE),
                        tuple(2L, GrantStatus.USED_UP),
                        tuple(1L, GrantStatus.EXPIRED));
        assertThat(page.asOf()).isEqualTo(NOW);
        assertThat(page.nextBefore()).isNull();
    }

    @Test
    @DisplayName("A grant shows the expiry in force: recomputed when the deployment recomputes expiry")
    void grantsShowTheExpiryInForce() {
        ServiceFixture retroactive = new ServiceFixture(properties(PolicyChangeMode.RETROACTIVE, false, List.of()));
        HistoryService recomputing = historyOver(retroactive);
        Instant storedAndPassed = Instant.parse("2026-06-01T00:00:00Z");
        when(retroactive.history.grants("alice", NEWEST, 51)).thenReturn(List.of(grantRow(1, 5, storedAndPassed)));

        GrantView grant = recomputing.grants("alice", null, null).items().get(0);

        assertThat(grant.expiresAt()).isEqualTo(Instant.parse("2027-03-02T00:00:00Z"));
        assertThat(grant.status()).isEqualTo(GrantStatus.AVAILABLE);
    }

    @Test
    @DisplayName("One record more than the page is fetched, to say where the next page starts, and is not shown")
    void aPageSaysWhereTheNextOneStarts() {
        when(db.history.purchases("alice", NEWEST, 3))
                .thenReturn(List.of(purchaseRow(9), purchaseRow(8), purchaseRow(7)));
        when(db.history.purchases("alice", 8, 3)).thenReturn(List.of(purchaseRow(7)));

        Page<PurchaseView> first = service.purchases("alice", "2", null);
        assertThat(first.items()).extracting(PurchaseView::purchaseId).containsExactly("order-9", "order-8");
        assertThat(first.nextBefore()).isEqualTo(8);

        Page<PurchaseView> last = service.purchases("alice", "2", "8");
        assertThat(last.items()).extracting(PurchaseView::purchaseId).containsExactly("order-7");
        assertThat(last.nextBefore()).isNull();
    }

    @Test
    @DisplayName("Each journal entry is described in a sentence naming what was behind it")
    void activityIsDescribedInSentences() {
        when(db.history.journal("alice", NEWEST, 51))
                .thenReturn(List.of(
                        new JournalRow(4, "ADJUST", -3, NOW, null, null, null, null, null, null, null, null),
                        new JournalRow(
                                3, "REFUND", -1, NOW, "order-1", 5099L, "USD", null, null, null, "refund-1", 100L),
                        new JournalRow(
                                2, "REDEEM", -50, NOW, null, null, null, 99L, "free-coffee", "Free coffee", null, null),
                        new JournalRow(1, "EARN", 50, NOW, "order-1", 5099L, "USD", null, null, null, null, null)));

        Page<ActivityView> page = service.activity("alice", null, null);

        assertThat(page.items())
                .extracting(ActivityView::description)
                .containsExactly(
                        "ADJUST of 3 points",
                        "Refund refund-1 of 1.00 USD on purchase order-1 reversed 1 point",
                        "Spent 50 points on Free coffee (free-coffee)",
                        "Earned 50 points on purchase order-1 (50.99 USD)");
        assertThat(page.items().get(1).refund().amount()).isEqualByComparingTo("1.00");
        assertThat(page.items().get(2).redemption().redemptionId()).isEqualTo(99);
        assertThat(page.items().get(3).purchase().amount()).isEqualByComparingTo("50.99");
    }

    @Test
    @DisplayName("A debt entry says whether points came to be owed or were repaid")
    void debtEntriesSayOwedOrRepaid() {
        when(db.history.debtEntries("alice", NEWEST, 51))
                .thenReturn(List.of(
                        new DebtRow(2, -30, null, 7L, "order-2", NOW),
                        new DebtRow(1, 50, "refund-1", null, null, EARLIER)));

        Page<DebtView> page = service.debt("alice", null, null);

        assertThat(page.items())
                .containsExactly(
                        new DebtView(2, DebtChange.REPAID, -30, null, 7L, "order-2", NOW),
                        new DebtView(1, DebtChange.OWED, 50, "refund-1", null, null, EARLIER));
    }

    @Test
    @DisplayName("A redemption carries the grants it drew on; the extra record fetched is not looked up")
    void redemptionsCarryTheGrantsTheyDrewOn() {
        when(db.history.redemptions("alice", NEWEST, 2))
                .thenReturn(List.of(
                        new RedemptionHistoryRow(99, "free-coffee", 50, "key-2", NOW),
                        new RedemptionHistoryRow(98, "free-coffee", 50, "key-1", EARLIER)));
        when(db.history.takenByRedemptions(List.of(99L)))
                .thenReturn(
                        List.of(new TakenRow(99, 1, 30, EARLIER, EXPIRES), new TakenRow(99, 2, 20, EARLIER, EXPIRES)));

        Page<RedemptionView> page = service.redemptions("alice", "1", null);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).allocations())
                .containsExactly(new AllocationView(1, 30, EXPIRES), new AllocationView(2, 20, EXPIRES));
        assertThat(page.nextBefore()).isEqualTo(99);
        verify(db.history).takenByRedemptions(List.of(99L));
    }

    @Test
    @DisplayName("The list of customers is refused unless the deployment switches it on")
    void theCustomerListIsOffUnlessSwitchedOn() {
        assertRefused(ErrorCode.NOT_FOUND, () -> service.customers(null, null));
        verify(db.customers, never()).listAfter(any(), anyInt());

        ServiceFixture demo = new ServiceFixture(properties(PolicyChangeMode.PROSPECTIVE, true, List.of()));
        when(demo.customers.listAfter("", 3))
                .thenReturn(List.of(
                        new CustomerRow("alice", EARLIER),
                        new CustomerRow("bob", EARLIER),
                        new CustomerRow("carol", NOW)));

        CustomerPage page = historyOver(demo).customers("2", null);

        assertThat(page.items()).containsExactly(new CustomerView("alice", EARLIER), new CustomerView("bob", EARLIER));
        assertThat(page.nextAfter()).isEqualTo("bob");
    }

    @Test
    @DisplayName("A customer who does not exist has no history, and an invalid page is refused before any read")
    void noHistoryForNobodyAndNoReadForABadPage() {
        assertRefused(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.activity("nobody", null, null));
        assertRefused(ErrorCode.VALIDATION_FAILED, () -> service.refunds("alice", "0", null));
        assertRefused(ErrorCode.VALIDATION_FAILED, () -> service.activity("alice", "201", null));
        verifyNoInteractions(db.history);
    }
}
