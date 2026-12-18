package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.assertRefused;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.TierRules;
import com.loyaltypoints.service.Results.NextTier;
import com.loyaltypoints.service.Results.TierResult;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Where a tier comes from, with the database stood in for. */
class TierServiceTest {

    private final ServiceFixture db = new ServiceFixture();

    @Test
    @DisplayName("The tier comes from what was earned in the last twelve months, less what refunds reversed")
    void tierComesFromTheLastTwelveMonths() {
        TierService service = new TierService(
                db.customers, db.purchases, new TierRules(db.properties.tiers().levels()), db.properties, db.time);
        db.customerExists("alice");
        Instant since = Instant.parse("2025-06-15T10:00:00Z");
        when(db.purchases.netPointsEarnedSince("alice", since)).thenReturn(620L, 100L, 2000L);

        TierResult silver = service.tier("alice");
        assertThat(silver.tier()).isEqualTo("Silver");
        assertThat(silver.qualifyingPoints()).isEqualTo(620);
        assertThat(silver.qualifyingSince()).isEqualTo(since);
        assertThat(silver.nextTier()).isEqualTo(new NextTier("Gold", 1380));

        TierResult none = service.tier("alice");
        assertThat(none.tier()).isNull();
        assertThat(none.nextTier()).isEqualTo(new NextTier("Silver", 400));

        TierResult top = service.tier("alice");
        assertThat(top.tier()).isEqualTo("Gold");
        assertThat(top.nextTier()).isNull();

        assertRefused(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.tier("nobody"));
    }
}
