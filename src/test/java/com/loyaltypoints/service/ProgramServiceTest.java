package com.loyaltypoints.service;

import static com.loyaltypoints.service.ServiceFixture.POLICY;
import static com.loyaltypoints.service.ServiceFixture.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.loyaltypoints.config.LoyaltyProperties.RewardDefinition;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.domain.TierRules;
import com.loyaltypoints.repository.CatalogRepository.RewardRow;
import com.loyaltypoints.service.Results.ProgramResult;
import com.loyaltypoints.service.Results.RewardView;
import com.loyaltypoints.service.Results.TierLevel;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The program as configured: what the service says it is, and what the catalog job writes. */
class ProgramServiceTest {

    private final ServiceFixture db = new ServiceFixture();

    @Test
    @DisplayName("The program is described from its configuration")
    void theProgramIsDescribedFromItsConfiguration() {
        ProgramService service = new ProgramService(
                db.properties,
                db.calculator,
                new TierRules(db.properties.tiers().levels()),
                db.catalog);

        ProgramResult program = service.program();

        assertThat(program.name()).isEqualTo("Test program");
        assertThat(program.currency()).isEqualTo("USD");
        assertThat(program.pointsPerUnit()).isEqualTo(1);
        assertThat(program.expiryPolicy()).isEqualTo(POLICY.code());
        assertThat(program.policyChangeMode()).isEqualTo("PROSPECTIVE");
        assertThat(program.tierWindowMonths()).isEqualTo(12);
        assertThat(program.tiers()).containsExactly(new TierLevel("Silver", 500), new TierLevel("Gold", 2000));
    }

    @Test
    @DisplayName("The catalog job applies every configured reward and retires the ones no longer configured")
    void theCatalogJobAppliesTheConfiguredRewards() {
        ServiceFixture configured = new ServiceFixture(properties(
                PolicyChangeMode.PROSPECTIVE,
                false,
                List.of(
                        new RewardDefinition("free-coffee", "Free coffee", 50, null),
                        new RewardDefinition("retired-mug", "Mug", 10, false))));
        when(configured.catalog.retireRewardsOtherThan(any())).thenReturn(2);

        new CatalogSetup(configured.catalog, configured.properties).run(null);

        verify(configured.catalog).applyReward("free-coffee", "Free coffee", 50, true);
        verify(configured.catalog).applyReward("retired-mug", "Mug", 10, false);
        verify(configured.catalog).retireRewardsOtherThan(List.of("free-coffee", "retired-mug"));
    }

    @Test
    @DisplayName("The catalog a caller sees is the active rewards, as code, name and cost")
    void rewardsAreListedFromTheCatalog() {
        ProgramService service = new ProgramService(
                db.properties,
                db.calculator,
                new TierRules(db.properties.tiers().levels()),
                db.catalog);
        when(db.catalog.findActiveRewards()).thenReturn(List.of(new RewardRow("free-coffee", "Free coffee", 50, true)));

        assertThat(service.rewards()).containsExactly(new RewardView("free-coffee", "Free coffee", 50));
    }
}
