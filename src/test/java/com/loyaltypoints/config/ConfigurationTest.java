package com.loyaltypoints.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.config.LoyaltyProperties.Earn;
import com.loyaltypoints.config.LoyaltyProperties.Expiry;
import com.loyaltypoints.config.LoyaltyProperties.Features;
import com.loyaltypoints.config.LoyaltyProperties.Limits;
import com.loyaltypoints.config.LoyaltyProperties.Program;
import com.loyaltypoints.config.LoyaltyProperties.RewardDefinition;
import com.loyaltypoints.config.LoyaltyProperties.Tiers;
import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.PolicyChangeMode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Configuration is validated when it is bound, so a bad value stops startup and names the setting. */
class ConfigurationTest {

    @Test
    @DisplayName("AC-18 a valid configuration binds")
    void validConfiguration() {
        Expiry expiry = new Expiry(
                "CALENDAR_12M_END_OF_DAY", "America/New_York", MonthEndRule.CLAMP, PolicyChangeMode.PROSPECTIVE);
        assertThat(expiry.zoneId().getId()).isEqualTo("America/New_York");
    }

    @Test
    @DisplayName("AC-18 invalid configuration values are refused with a message naming the property")
    void invalidConfigurationIsRefused() {
        assertThatThrownBy(() -> new Expiry("X", "Mars/Olympus", MonthEndRule.CLAMP, PolicyChangeMode.PROSPECTIVE))
                .hasMessageContaining("loyalty.expiry.zone");
        assertThatThrownBy(() -> new Expiry(" ", "UTC", MonthEndRule.CLAMP, PolicyChangeMode.PROSPECTIVE))
                .hasMessageContaining("loyalty.expiry.default-policy");
        assertThatThrownBy(() -> new Expiry("X", "UTC", null, PolicyChangeMode.PROSPECTIVE))
                .hasMessageContaining("loyalty.expiry.month-end-rule");
        assertThatThrownBy(() -> new Earn(0)).hasMessageContaining("loyalty.earn.points-per-unit");
        assertThatThrownBy(() -> new Limits(new BigDecimal("-1"), 16384, Duration.ofMinutes(5), 1))
                .hasMessageContaining("loyalty.limits.max-purchase-amount");
        assertThatThrownBy(() -> new Limits(BigDecimal.TEN, 10, Duration.ofMinutes(5), 1))
                .hasMessageContaining("loyalty.limits.max-request-bytes");
        assertThatThrownBy(() -> new Limits(BigDecimal.TEN, 16384, Duration.ofDays(2), 1))
                .hasMessageContaining("loyalty.limits.future-purchase-tolerance");
        assertThatThrownBy(() -> new Limits(BigDecimal.TEN, 16384, Duration.ofMinutes(5), 0))
                .hasMessageContaining("loyalty.limits.retry-after-seconds");
        assertThatThrownBy(() -> new LoyaltyProperties(
                        new Program("Any"),
                        "",
                        new Earn(1),
                        null,
                        null,
                        null,
                        null,
                        new Features(false, false, false),
                        null))
                .hasMessageContaining("loyalty.currency");
        assertThatThrownBy(() -> new Tiers(0, List.of())).hasMessageContaining("loyalty.tiers.window-months");
        assertThatThrownBy(() -> new Program(" ")).hasMessageContaining("loyalty.program.name");
        assertThatThrownBy(() -> new RewardDefinition("Free Coffee", "Free coffee", 50, null))
                .hasMessageContaining("loyalty.rewards");
        assertThatThrownBy(() -> new RewardDefinition("free-coffee", "Free coffee", 0, null))
                .hasMessageContaining("cost-points of free-coffee");
    }

    @Test
    @DisplayName(
            "A program with no tiers and no rewards is a valid program; a reward is redeemable unless it says otherwise")
    void aProgramNeedsNeitherTiersNorRewards() {
        assertThat(new Tiers(12, null).levels()).isEmpty();
        assertThat(new RewardDefinition("free-coffee", "Free coffee", 50, null).redeemable())
                .isTrue();
        assertThat(new RewardDefinition("old-mug", "Mug", 100, false).redeemable())
                .isFalse();
    }
}
