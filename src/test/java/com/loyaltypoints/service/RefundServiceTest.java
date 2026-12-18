package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EARLIER;
import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static com.loyaltypoints.service.ServiceFixture.grant;
import static com.loyaltypoints.service.ServiceFixture.purchase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.repository.RefundRepository.RefundRow;
import com.loyaltypoints.repository.RefundRepository.RefundTotalsRow;
import com.loyaltypoints.service.Results.RefundBreakdown;
import com.loyaltypoints.service.Results.RefundResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Where a refund finds the points it takes back, with the database stood in for. */
class RefundServiceTest {

    private static final BigDecimal FIFTY = new BigDecimal("50.00");

    private final ServiceFixture db = new ServiceFixture();
    private final RefundService service =
            new RefundService(db.purchases, db.refunds, db.account, db.currency, db.calculator, db.time);

    /** Purchase 11, "order-1": 50.00 for 50 points, held in grant 7. Nothing refunded yet. */
    @BeforeEach
    void aliceBoughtForFiftyAndEarnedFifty() {
        db.customerExists("alice");
        when(db.purchases.findByPurchaseId("order-1"))
                .thenReturn(Optional.of(purchase(11, "order-1", "alice", 5000, 7L)));
        when(db.refunds.totalsForPurchase(11)).thenReturn(new RefundTotalsRow(0, 0));
        refundIsStoredAs(Optional.of(21L));
    }

    private void refundIsStoredAs(Optional<Long> refundRef) {
        when(db.refunds.insertIfAbsent(
                        any(), any(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(),
                        any()))
                .thenReturn(refundRef);
    }

    private void purchasesOwnGrantHolds(long remainingPoints, Instant expiresAt) {
        when(db.grants.findByPurchaseRef(11))
                .thenReturn(Optional.of(new OpenGrant(7, remainingPoints, EARLIER, expiresAt)));
    }

    private void nothingStored() {
        verify(db.refunds, never())
                .insertIfAbsent(
                        any(), any(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong(),
                        any());
        verify(db.grants, never()).consume(anyLong(), anyLong());
        verifyNoInteractions(db.ledger);
    }

    private RefundResult refund(String refundId, String amount) {
        return service.refund("alice", "order-1", refundId, new BigDecimal(amount), "USD");
    }

    @Test
    @DisplayName("Points not yet spent are taken back from the purchase's own grant")
    void unspentPointsComeFromThePurchasesOwnGrant() {
        purchasesOwnGrantHolds(50, EXPIRES);
        db.holds("alice", List.of(grant(7, 50, EXPIRES)), List.of());

        RefundResult result = refund("refund-1", "50.00");

        assertThat(result.pointsReversed()).isEqualTo(50);
        assertThat(result.breakdown()).isEqualTo(new RefundBreakdown(50, 0, 0, 0));
        assertThat(result.refundedTotal()).isEqualByComparingTo(FIFTY);
        assertThat(result.purchaseAmount()).isEqualByComparingTo(FIFTY);
        assertThat(result.availablePoints()).isZero();
        assertThat(result.debtPoints()).isZero();
        assertThat(result.refundedAt()).isEqualTo(NOW);
        assertThat(result.replayed()).isFalse();

        verify(db.refunds).insertIfAbsent("refund-1", "alice", 11L, 5000L, 50L, 50L, 0L, 0L, 0L, NOW);
        verify(db.grants).consume(7, 50);
        verify(db.refunds).insertAllocation(21, 7, 50);
        verify(db.ledger).appendRefund("alice", 50, 11, 21, NOW);
        verify(db.debts, never()).appendOwed(any(), anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("Points already spent become a debt, and the journal carries the whole reversal")
    void spentPointsBecomeDebt() {
        purchasesOwnGrantHolds(0, EXPIRES);
        when(db.debts.outstanding("alice")).thenReturn(0L, 50L);

        RefundResult result = refund("refund-1", "50.00");

        assertThat(result.breakdown()).isEqualTo(new RefundBreakdown(0, 0, 0, 50));
        assertThat(result.debtPoints()).isEqualTo(50);
        verify(db.refunds).insertIfAbsent("refund-1", "alice", 11L, 5000L, 50L, 0L, 0L, 0L, 50L, NOW);
        verify(db.debts).appendOwed("alice", 50, 21, NOW);
        verify(db.ledger).appendRefund("alice", 50, 11, 21, NOW);
        verify(db.grants, never()).consume(anyLong(), anyLong());
    }

    @Test
    @DisplayName("The customer's other points are taken before anything becomes debt")
    void otherPointsAreTakenBeforeDebt() {
        purchasesOwnGrantHolds(10, EXPIRES);
        db.holds("alice", grant(7, 10, EXPIRES), grant(8, 25, EXPIRES));

        RefundResult result = refund("refund-1", "50.00");

        assertThat(result.breakdown()).isEqualTo(new RefundBreakdown(10, 0, 25, 15));
        verify(db.refunds).insertIfAbsent("refund-1", "alice", 11L, 5000L, 50L, 10L, 0L, 25L, 15L, NOW);
        verify(db.grants).consume(7, 10);
        verify(db.refunds).insertAllocation(21, 7, 10);
        verify(db.grants).consume(8, 25);
        verify(db.refunds).insertAllocation(21, 8, 25);
        verify(db.debts).appendOwed("alice", 15, 21, NOW);
    }

    @Test
    @DisplayName("Points that expired unused are written off: nothing is owed for them")
    void pointsThatExpiredUnusedAreWrittenOff() {
        purchasesOwnGrantHolds(50, NOW.minusSeconds(1));

        RefundResult result = refund("refund-1", "50.00");

        assertThat(result.breakdown()).isEqualTo(new RefundBreakdown(0, 50, 0, 0));
        assertThat(result.debtPoints()).isZero();
        verify(db.grants).consume(7, 50);
        verify(db.ledger).appendRefund("alice", 50, 11, 21, NOW);
        verify(db.debts, never()).appendOwed(any(), anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("A part refund that costs no whole point is recorded and reverses nothing")
    void aPartRefundBelowAWholePointReversesNothing() {
        when(db.purchases.findByPurchaseId("order-1"))
                .thenReturn(Optional.of(purchase(11, "order-1", "alice", 5099, 7L)));
        purchasesOwnGrantHolds(50, EXPIRES);

        RefundResult result = refund("refund-1", "0.99");

        assertThat(result.pointsReversed()).isZero();
        verify(db.refunds).insertIfAbsent("refund-1", "alice", 11L, 99L, 0L, 0L, 0L, 0L, 0L, NOW);
        verify(db.grants, never()).consume(anyLong(), anyLong());
        verify(db.debts, never()).appendOwed(any(), anyLong(), anyLong(), any());
        verifyNoInteractions(db.ledger);
    }

    @Test
    @DisplayName("More than is left of the purchase cannot be refunded, and the refusal says how much is left")
    void moreThanWhatIsLeftIsRefused() {
        when(db.refunds.totalsForPurchase(11)).thenReturn(new RefundTotalsRow(4000, 40));

        assertThatThrownBy(() -> refund("refund-2", "20.00"))
                .isInstanceOfSatisfying(LoyaltyException.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo(ErrorCode.REFUND_EXCEEDS_PURCHASE);
                    assertThat((BigDecimal) refusal.properties().get("refundableAmount"))
                            .isEqualByComparingTo("10.00");
                });
        nothingStored();
    }

    @Test
    @DisplayName("Another customer's purchase is reported exactly like one that does not exist")
    void anotherCustomersPurchaseLooksLikeNone() {
        db.customerExists("bob");

        assertRefused(ErrorCode.PURCHASE_NOT_FOUND, () -> service.refund("bob", "order-1", "refund-1", FIFTY, "USD"));
        assertRefused(ErrorCode.PURCHASE_NOT_FOUND, () -> service.refund("alice", "order-9", "refund-1", FIFTY, "USD"));
        nothingStored();
    }

    @Test
    @DisplayName("The same refund sent again returns the first result and reverses nothing more")
    void aRepeatedRefundIsReplayed() {
        when(db.refunds.findByRefundId("refund-1"))
                .thenReturn(Optional.of(
                        new RefundRow(21, "refund-1", "alice", 11, "order-1", 5000, 50, 50, 0, 0, 0, EARLIER)));
        when(db.refunds.totalsForPurchase(11)).thenReturn(new RefundTotalsRow(5000, 50));

        RefundResult result = refund("refund-1", "50.00");

        assertThat(result.replayed()).isTrue();
        assertThat(result.refundedAt()).isEqualTo(EARLIER);
        assertThat(result.pointsReversed()).isEqualTo(50);
        assertThat(result.breakdown()).isEqualTo(new RefundBreakdown(50, 0, 0, 0));
        assertThat(result.refundedTotal()).isEqualByComparingTo(FIFTY);
        nothingStored();
    }

    @Test
    @DisplayName("A refund id already used for a different refund is refused, also when it is taken meanwhile")
    void aRefundIdUsedForAnotherRefundIsAConflict() {
        when(db.refunds.findByRefundId("refund-1"))
                .thenReturn(Optional.of(
                        new RefundRow(21, "refund-1", "alice", 11, "order-1", 1000, 10, 10, 0, 0, 0, EARLIER)));
        assertRefused(ErrorCode.REFUND_CONFLICT, () -> refund("refund-1", "50.00"));

        purchasesOwnGrantHolds(50, EXPIRES);
        refundIsStoredAs(Optional.empty());
        assertRefused(ErrorCode.REFUND_CONFLICT, () -> refund("refund-2", "50.00"));

        verify(db.grants, never()).consume(anyLong(), anyLong());
        verifyNoInteractions(db.ledger);
    }

    @Test
    @DisplayName("A customer who does not exist has nothing to refund")
    void anUnknownCustomerHasNothingToRefund() {
        assertRefused(
                ErrorCode.CUSTOMER_NOT_FOUND, () -> service.refund("nobody", "order-1", "refund-1", FIFTY, "USD"));
        verifyNoInteractions(db.purchases, db.refunds);
    }
}
