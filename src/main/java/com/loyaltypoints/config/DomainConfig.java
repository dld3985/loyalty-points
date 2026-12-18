package com.loyaltypoints.config;

import com.loyaltypoints.domain.CurrencyPolicy;
import com.loyaltypoints.domain.ExpiryCalculator;
import com.loyaltypoints.domain.PointsCalculator;
import com.loyaltypoints.domain.TierRules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds the pure domain objects from validated configuration. */
@Configuration(proxyBeanMethods = false)
public class DomainConfig {

    @Bean
    CurrencyPolicy currencyPolicy(LoyaltyProperties properties) {
        return new CurrencyPolicy(properties.currency(), properties.limits().maxPurchaseAmount());
    }

    @Bean
    PointsCalculator pointsCalculator(CurrencyPolicy currencyPolicy, LoyaltyProperties properties) {
        return new PointsCalculator(currencyPolicy, properties.earn().pointsPerUnit());
    }

    @Bean
    TierRules tierRules(LoyaltyProperties properties) {
        return new TierRules(properties.tiers().levels());
    }

    @Bean
    ExpiryCalculator expiryCalculator(LoyaltyProperties properties) {
        return new ExpiryCalculator(
                properties.expiry().zoneId(), properties.expiry().monthEndRule());
    }
}
