package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EARLIER;
import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static com.loyaltypoints.service.ServiceFixture.grant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.repository.CatalogRepository.RewardRow;
import com.loyaltypoints.repository.RedemptionRepository.AllocationRow;
import com.loyaltypoints.repository.RedemptionRepository.RedemptionRow;
import com.loyaltypoints.service.Results.AllocationView;
import com.loyaltypoints.service.Results.RedemptionResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** What a redemption decides, with the database stood in for. */
class RedemptionServiceTest {

    private static final Instant SOONER = EXPIRES.minusSeconds(86_400);

    private final ServiceFixture db = new ServiceFixture();
    private final RedemptionService service = new RedemptionService(db.catalog, db.redemptions, db.account, db.time);

    @BeforeEach
    void aCustomerAndARewardOfFiftyPoints() {
        db.customerExists("alice");
        when(db.catalog.findReward("free-coffee"))
                .thenReturn(Optional.of(new RewardRow("free-coffee", "Free coffee", 50, true)));
        when(db.redemptions.insert(any(), any(), anyLong(), any(), any())).thenReturn(99L);
    }

    private void neverRedeemed() {
        verify(db.redemptions, never()).insert(any(), any(), anyLong(), any(), any());
        verify(db.grants, never()).consume(anyLong(), anyLong());
        verifyNoInteractions(db.ledger);
    }

    @Test
    @DisplayName("A redemption spends the points closest to expiry first, and records where they came from")
    void aRedemptionSpendsThePointsClosestToExpiryFirst() {
        db.holds("alice", grant(2, 100, EXPIRES), grant(1, 30, SOONER));

        RedemptionResult result = service.redeem("alice", "key-1", "free-coffee");

        assertThat(result.redemptionId()).isEqualTo(99);
        assertThat(result.pointsSpent()).isEqualTo(50);
        assertThat(result.allocations())
                .containsExactly(new AllocationView(1, 30, SOONER), new AllocationView(2, 20, EXPIRES));
        assertThat(result.availablePoints()).isEqualTo(80);
        assertThat(result.replayed()).isFalse();

        InOrder order = inOrder(db.customers, db.redemptions, db.grants, db.ledger);
        order.verify(db.customers).lock("alice");
        order.verify(db.redemptions).findByIdempotencyKey("alice", "key-1");
        order.verify(db.redemptions).insert("alice", "free-coffee", 50, "key-1", NOW);
        order.verify(db.grants).consume(1, 30);
        order.verify(db.redemptions).insertAllocation(99, 1, 30);
        order.verify(db.grants).consume(2, 20);
        order.verify(db.redemptions).insertAllocation(99, 2, 20);
        order.verify(db.ledger).appendRedeem("alice", 50, 99, NOW);
    }

    @Test
    @DisplayName("A customer who does not exist cannot redeem, and nothing is looked up for them")
    void anUnknownCustomerCannotRedeem() {
        assertRefused(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.redeem("nobody", "key-1", "free-coffee"));
        verifyNoInteractions(db.redemptions, db.catalog, db.grants);
    }

    @Test
    @DisplayName("A reward that does not exist, or is no longer offered, cannot be redeemed")
    void anUnknownOrRetiredRewardCannotBeRedeemed() {
        db.holds("alice", grant(1, 500, EXPIRES));
        when(db.catalog.findReward("retired-mug"))
                .thenReturn(Optional.of(new RewardRow("retired-mug", "Mug", 10, false)));

        assertRefused(ErrorCode.REWARD_NOT_FOUND, () -> service.redeem("alice", "key-1", "no-such-reward"));
        assertRefused(ErrorCode.REWARD_UNAVAILABLE, () -> service.redeem("alice", "key-2", "retired-mug"));
        neverRedeemed();
    }

    @Test
    @DisplayName("Too few points: the redemption is refused and nothing is spent")
    void tooFewPointsSpendsNothing() {
        db.holds("alice", grant(1, 49, EXPIRES));

        assertRefused(ErrorCode.INSUFFICIENT_POINTS, () -> service.redeem("alice", "key-1", "free-coffee"));
        neverRedeemed();
    }

    @Test
    @DisplayName("Points whose expiry has arrived are not spent, even if the database returns them")
    void expiredPointsAreNotSpent() {
        db.holds("alice", grant(1, 500, NOW));

        assertRefused(ErrorCode.INSUFFICIENT_POINTS, () -> service.redeem("alice", "key-1", "free-coffee"));
        neverRedeemed();
    }

    @Test
    @DisplayName("What the customer owes is paid from their points before anything can be spent")
    void debtIsPaidBeforeAnythingIsSpent() {
        when(db.debts.outstanding("alice")).thenReturn(40L);
        db.holds("alice", List.of(grant(1, 50, EXPIRES)), List.of(grant(1, 10, EXPIRES)));

        assertRefused(ErrorCode.INSUFFICIENT_POINTS, () -> service.redeem("alice", "key-1", "free-coffee"));

        verify(db.grants).consume(1, 40);
        verify(db.debts).appendRepaid("alice", 40, 1, NOW);
        verify(db.redemptions, never()).insert(any(), any(), anyLong(), any(), any());
    }

    @Test
    @DisplayName("The same redemption sent again returns the first result and spends nothing more")
    void aRepeatedRedemptionIsReplayed() {
        when(db.redemptions.findByIdempotencyKey("alice", "key-1"))
                .thenReturn(Optional.of(new RedemptionRow(99, "alice", "free-coffee", 50, "key-1", EARLIER)));
        when(db.redemptions.findAllocations(99)).thenReturn(List.of(new AllocationRow(1, 50, EXPIRES)));
        db.holds("alice", grant(2, 20, EXPIRES));

        RedemptionResult result = service.redeem("alice", "key-1", "free-coffee");

        assertThat(result.replayed()).isTrue();
        assertThat(result.redeemedAt()).isEqualTo(EARLIER);
        assertThat(result.allocations()).containsExactly(new AllocationView(1, 50, EXPIRES));
        assertThat(result.availablePoints()).isEqualTo(20);
        neverRedeemed();
    }

    @Test
    @DisplayName("An idempotency key used again for a different reward is refused")
    void aKeyReusedForAnotherRewardIsAConflict() {
        when(db.redemptions.findByIdempotencyKey("alice", "key-1"))
                .thenReturn(Optional.of(new RedemptionRow(99, "alice", "free-lunch", 150, "key-1", EARLIER)));

        assertRefused(ErrorCode.IDEMPOTENCY_KEY_CONFLICT, () -> service.redeem("alice", "key-1", "free-coffee"));
        neverRedeemed();
    }
}
