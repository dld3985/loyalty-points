package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.POLICY;
import static com.loyaltypoints.service.ServiceFixture.expiryCalculator;
import static com.loyaltypoints.service.ServiceFixture.grant;
import static com.loyaltypoints.service.ServiceFixture.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.repository.CatalogRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** How a customer's points are held: which grants count, how debt is paid, when the rules are read. */
class PointsAccountTest {

    private static final Instant SOONER = EXPIRES.minusSeconds(86_400);

    private final ServiceFixture db = new ServiceFixture();

    @Test
    @DisplayName("With expiry fixed when earned, the database is asked to leave out what has expired")
    void prospectiveExpiryUsesTheStoredInstant() {
        OpenGrant storedExpiryPassed =
                new OpenGrant(5, 40, Instant.parse("2025-09-10T08:00:00Z"), Instant.parse("2026-06-01T00:00:00Z"));
        db.holds("alice", storedExpiryPassed);

        assertThat(db.account.usable("alice", NOW)).isEmpty();
        verify(db.grants).findOpen("alice", NOW);
    }

    @Test
    @DisplayName("With expiry recomputed, every open grant is read and the current policy decides")
    void retroactiveExpiryIsRecomputedUnderTheCurrentPolicy() {
        ServiceFixture retroactive = new ServiceFixture(properties(PolicyChangeMode.RETROACTIVE, false, List.of()));
        Instant earnedAt = Instant.parse("2025-09-10T08:00:00Z");
        retroactive.holds("alice", new OpenGrant(5, 40, earnedAt, Instant.parse("2026-06-01T00:00:00Z")));

        List<UsableGrant> usable = retroactive.account.usable("alice", NOW);

        assertThat(usable).containsExactly(new UsableGrant(5, 40, earnedAt, Instant.parse("2026-09-11T00:00:00Z")));
        verify(retroactive.grants).findOpen("alice", null);
    }

    @Test
    @DisplayName("Debt is paid only as far as the points go, and nothing is touched when nothing is owed")
    void debtIsSettledAsFarAsThePointsGo() {
        db.holds("alice", grant(1, 30, SOONER), grant(2, 20, EXPIRES));

        assertThat(db.account.settleDebt("alice", NOW)).isZero();
        verify(db.grants, never()).consume(anyLong(), anyLong());

        when(db.debts.outstanding("alice")).thenReturn(80L);
        assertThat(db.account.settleDebt("alice", NOW)).isEqualTo(50);
        verify(db.grants).consume(1, 30);
        verify(db.debts).appendRepaid("alice", 30, 1, NOW);
        verify(db.grants).consume(2, 20);
        verify(db.debts).appendRepaid("alice", 20, 2, NOW);
    }

    @Test
    @DisplayName("An expiry instant is exclusive: points are usable strictly before it")
    void anExpiryInstantIsExclusive() {
        assertThat(db.account.hasExpired(grant(1, 10, NOW), NOW)).isTrue();
        assertThat(db.account.hasExpired(grant(1, 10, NOW.plusNanos(1_000)), NOW))
                .isFalse();
    }

    @Test
    @DisplayName("The expiry offering is read once; one that is not in the database stops the service")
    void theExpiryOfferingIsReadOnceAndMustExist() {
        db.rules.get();
        db.rules.get();
        verify(db.catalog, times(1)).findActiveExpiryPolicy(POLICY.code());

        RulesInForce unknown =
                new RulesInForce(mock(CatalogRepository.class), expiryCalculator(db.properties), db.properties);
        assertThatThrownBy(unknown::get)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loyalty.expiry.default-policy");
    }
}
