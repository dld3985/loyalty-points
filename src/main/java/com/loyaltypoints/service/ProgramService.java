package com.loyaltypoints.service;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.domain.PointsCalculator;
import com.loyaltypoints.domain.TierRules;
import com.loyaltypoints.repository.CatalogRepository;
import com.loyaltypoints.service.Results.ProgramResult;
import com.loyaltypoints.service.Results.RewardView;
import com.loyaltypoints.service.Results.TierLevel;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What this deployment's program is: its name, currency, earn rate, expiry and tiers. For
 * whoever shows the program to a customer, so that no name or threshold has to be repeated
 * in a front end. The rewards it offers are listed beside it.
 */
@Service
public class ProgramService {

    private final LoyaltyProperties properties;
    private final PointsCalculator calculator;
    private final TierRules tiers;
    private final CatalogRepository catalog;

    public ProgramService(
            LoyaltyProperties properties, PointsCalculator calculator, TierRules tiers, CatalogRepository catalog) {
        this.properties = properties;
        this.calculator = calculator;
        this.tiers = tiers;
        this.catalog = catalog;
    }

    public ProgramResult program() {
        return new ProgramResult(
                properties.program().name(),
                properties.currency(),
                properties.earn().pointsPerUnit(),
                calculator.ruleId(),
                properties.expiry().defaultPolicy(),
                properties.expiry().zone(),
                properties.expiry().monthEndRule().name(),
                properties.expiry().policyChangeMode().name(),
                properties.tiers().windowMonths(),
                tiers.levels().stream()
                        .map(level -> new TierLevel(level.name(), level.minimumPoints()))
                        .toList());
    }

    /** The rewards a customer can redeem now, as the catalog holds them. */
    @Transactional(readOnly = true)
    public List<RewardView> rewards() {
        return catalog.findActiveRewards().stream()
                .map(reward -> new RewardView(reward.code(), reward.name(), reward.costPoints()))
                .toList();
    }
}
