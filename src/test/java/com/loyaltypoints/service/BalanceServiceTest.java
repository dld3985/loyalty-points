package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.EXPIRES;
import static com.loyaltypoints.service.ServiceFixture.NOW;
import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static com.loyaltypoints.service.ServiceFixture.grant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.service.Results.BalanceResult;
import com.loyaltypoints.service.Results.NextExpiry;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What a balance counts, with the database stood in for. */
class BalanceServiceTest {

    private static final Instant SOONER = EXPIRES.minusSeconds(86_400);

    private final ServiceFixture db = new ServiceFixture();
    private final BalanceService service = new BalanceService(db.account, db.time);

    @Test
    @DisplayName("The balance counts only points that have not expired; debt is shown beside it and in the net")
    void balanceCountsUsablePointsAndShowsDebtSeparately() {
        db.customerExists("alice");
        db.holds("alice", grant(3, 100, EXPIRES), grant(1, 30, SOONER), grant(2, 20, SOONER), grant(4, 500, NOW));
        when(db.debts.outstanding("alice")).thenReturn(40L);

        BalanceResult balance = service.balance("alice");

        assertThat(balance.availablePoints()).isEqualTo(150);
        assertThat(balance.debtPoints()).isEqualTo(40);
        assertThat(balance.netPoints()).isEqualTo(110);
        assertThat(balance.nextExpiry()).isEqualTo(new NextExpiry(50, SOONER));
        assertThat(balance.asOf()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("A customer with no points has no next expiry; a customer who does not exist has no balance")
    void balanceOfNothingAndOfNobody() {
        db.customerExists("alice");

        BalanceResult balance = service.balance("alice");

        assertThat(balance.availablePoints()).isZero();
        assertThat(balance.nextExpiry()).isNull();
        assertRefused(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.balance("nobody"));
    }
}
