package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EARLIER;
import static com.loyaltypoints.service.ServiceFixture.EARN_RULE;
import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.POLICY;
import static com.loyaltypoints.service.ServiceFixture.POLICY_REF;
import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static com.loyaltypoints.service.ServiceFixture.properties;
import static com.loyaltypoints.service.ServiceFixture.purchase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.loyaltypoints.config.LoyaltyProperties.Limits;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.service.Results.PurchaseResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** What recording a purchase decides, with the database stood in for. */
class PurchaseServiceTest {

    private final ServiceFixture db = new ServiceFixture();
    private final PurchaseService service =
            new PurchaseService(db.purchases, db.account, db.currency, db.calculator, db.time, db.properties);

    private void purchaseIsNew(long purchaseRef) {
        when(db.purchases.insertIfAbsent(any(), any(), anyLong(), any(), any(), any(), anyLong(), any()))
                .thenReturn(Optional.of(purchaseRef));
    }

    private void purchaseWasRecordedBefore() {
        when(db.purchases.insertIfAbsent(any(), any(), anyLong(), any(), any(), any(), anyLong(), any()))
                .thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("A purchase earns a grant with its expiry and a journal entry, under the customer's lock")
    void aPurchaseEarnsAGrantAndAJournalEntry() {
        purchaseIsNew(11);

        PurchaseResult result = service.record("alice", "order-1", new BigDecimal("50.99"), "USD", null);

        assertThat(result.pointsEarned()).isEqualTo(50);
        assertThat(result.amount()).isEqualByComparingTo("50.99");
        assertThat(result.recordedAt()).isEqualTo(NOW);
        assertThat(result.expiresAt()).isEqualTo(EXPIRES);
        assertThat(result.expiryPolicy()).isEqualTo(POLICY_REF);
        assertThat(result.pointsAppliedToDebt()).isZero();
        assertThat(result.replayed()).isFalse();

        InOrder order = inOrder(db.customers, db.purchases, db.grants, db.ledger);
        order.verify(db.customers).ensureExists("alice", NOW);
        order.verify(db.customers).lock("alice");
        order.verify(db.purchases).insertIfAbsent("order-1", "alice", 5099L, "USD", null, NOW, 50L, EARN_RULE);
        order.verify(db.grants).insert("alice", 11L, 50L, NOW, EXPIRES, POLICY, "UTC", MonthEndRule.CLAMP);
        order.verify(db.ledger).appendEarn("alice", 50L, 11L, NOW);
    }

    @Test
    @DisplayName("A purchase too small to earn a point is recorded, and nothing else is")
    void aPurchaseTooSmallToEarnAPointEarnsNothing() {
        purchaseIsNew(11);

        PurchaseResult result = service.record("alice", "order-1", new BigDecimal("0.99"), "USD", null);

        assertThat(result.pointsEarned()).isZero();
        assertThat(result.expiresAt()).isNull();
        assertThat(result.expiryPolicy()).isNull();
        verify(db.purchases).insertIfAbsent("order-1", "alice", 99L, "USD", null, NOW, 0L, EARN_RULE);
        verifyNoInteractions(db.grants, db.ledger, db.debts);
    }

    @Test
    @DisplayName("Points earned while the customer owes points go to the debt first")
    void pointsEarnedWhileInDebtPayTheDebtFirst() {
        purchaseIsNew(11);
        when(db.debts.outstanding("alice")).thenReturn(30L);
        db.holds("alice", new OpenGrant(7, 50, NOW, EXPIRES));

        PurchaseResult result = service.record("alice", "order-1", new BigDecimal("50.00"), "USD", null);

        assertThat(result.pointsEarned()).isEqualTo(50);
        assertThat(result.pointsAppliedToDebt()).isEqualTo(30);
        verify(db.grants).consume(7, 30);
        verify(db.debts).appendRepaid("alice", 30, 7, NOW);
    }

    @Test
    @DisplayName("The same purchase sent again returns the first result and earns nothing more")
    void aRepeatedPurchaseIsReplayed() {
        purchaseWasRecordedBefore();
        when(db.purchases.findByPurchaseId("order-1"))
                .thenReturn(Optional.of(purchase(11, "order-1", "alice", 5000, 7L)));
        when(db.debts.repaidFrom(7)).thenReturn(20L);

        PurchaseResult result = service.record("alice", "order-1", new BigDecimal("50.00"), "USD", null);

        assertThat(result.replayed()).isTrue();
        assertThat(result.pointsEarned()).isEqualTo(50);
        assertThat(result.recordedAt()).isEqualTo(EARLIER);
        assertThat(result.expiresAt()).isEqualTo(EXPIRES);
        assertThat(result.pointsAppliedToDebt()).isEqualTo(20);
        verifyNoInteractions(db.grants, db.ledger);
    }

    @Test
    @DisplayName("A purchase id used again with another amount, or by another customer, is refused")
    void aPurchaseIdReusedWithOtherDetailsIsAConflict() {
        purchaseWasRecordedBefore();
        when(db.purchases.findByPurchaseId("order-1"))
                .thenReturn(Optional.of(purchase(11, "order-1", "alice", 5000, 7L)));

        assertRefused(
                ErrorCode.PURCHASE_CONFLICT,
                () -> service.record("alice", "order-1", new BigDecimal("60.00"), "USD", null));
        assertRefused(
                ErrorCode.PURCHASE_CONFLICT,
                () -> service.record("bob", "order-1", new BigDecimal("50.00"), "USD", null));
        verifyNoInteractions(db.grants, db.ledger);
    }

    @Test
    @DisplayName("A purchase dated in the future is refused; a few minutes of clock difference are not")
    void aPurchaseDatedInTheFutureIsRefused() {
        assertRefused(
                ErrorCode.VALIDATION_FAILED,
                () -> service.record(
                        "alice", "order-1", new BigDecimal("50.00"), "USD", NOW.plus(Duration.ofMinutes(6))));
        verifyNoInteractions(db.customers, db.purchases);

        purchaseIsNew(11);
        PurchaseResult result =
                service.record("alice", "order-1", new BigDecimal("50.00"), "USD", NOW.plus(Duration.ofMinutes(4)));
        assertThat(result.pointsEarned()).isEqualTo(50);
    }

    @Test
    @DisplayName("A request that is not valid is refused before a customer is created or locked")
    void anInvalidRequestTouchesNothing() {
        assertThatThrownBy(() -> service.record("alice", "order-1", new BigDecimal("50.00"), "EUR", null))
                .isInstanceOf(LoyaltyException.class);
        assertThatThrownBy(() -> service.record("not an id", "order-1", new BigDecimal("50.00"), "USD", null))
                .isInstanceOf(LoyaltyException.class);
        assertThatThrownBy(() -> service.record("alice", "order-1", new BigDecimal("-1.00"), "USD", null))
                .isInstanceOf(LoyaltyException.class);

        verifyNoInteractions(db.customers, db.purchases, db.grants, db.ledger);
        verify(db.time, never()).now();
    }

    @Test
    @DisplayName("How far ahead a purchase may be dated is the deployment's setting, not a number in the code")
    void theToleranceForAFutureDateIsConfigured() {
        ServiceFixture strict = new ServiceFixture(properties(
                PolicyChangeMode.PROSPECTIVE,
                false,
                List.of(),
                new Limits(new BigDecimal("1000000.00"), 16384, Duration.ZERO, 1)));
        PurchaseService exact = new PurchaseService(
                strict.purchases, strict.account, strict.currency, strict.calculator, strict.time, strict.properties);

        assertRefused(
                ErrorCode.VALIDATION_FAILED,
                () -> exact.record("alice", "order-1", new BigDecimal("50.00"), "USD", NOW.plusSeconds(1)));
        verifyNoInteractions(strict.customers, strict.purchases);
    }
}
