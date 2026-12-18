package com.loyaltypoints.service;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.domain.ExpiryCalculator;
import com.loyaltypoints.domain.ExpiryPolicy;
import com.loyaltypoints.domain.PointsLedgerRules;
import com.loyaltypoints.repository.CatalogRepository;
import org.springframework.stereotype.Component;

/**
 * The expiry rules in force for this process: the configured default offering (read once
 * from the database), the zone, the month-end rule and the policy-change mode.
 */
@Component
public class RulesInForce {

    private final CatalogRepository catalog;
    private final ExpiryCalculator calculator;
    private final LoyaltyProperties properties;
    private volatile PointsLedgerRules rules;

    public RulesInForce(CatalogRepository catalog, ExpiryCalculator calculator, LoyaltyProperties properties) {
        this.catalog = catalog;
        this.calculator = calculator;
        this.properties = properties;
    }

    public PointsLedgerRules get() {
        PointsLedgerRules current = rules;
        if (current == null) {
            String code = properties.expiry().defaultPolicy();
            ExpiryPolicy policy = catalog.findActiveExpiryPolicy(code)
                    .orElseThrow(() -> new IllegalStateException(
                            "loyalty.expiry.default-policy '" + code + "' is not an active row in expiry_policy"));
            current = new PointsLedgerRules(
                    calculator, policy, properties.expiry().policyChangeMode());
            rules = current;
        }
        return current;
    }
}
