package com.loyaltypoints.service;

import com.loyaltypoints.config.AppProfiles;
import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.config.LoyaltyProperties.RewardDefinition;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.CatalogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Brings the reward catalog in the database into line with the program's configuration. Part
 * of the one-shot migration job, after the schema migrations: the catalog is reference data,
 * and only that job, as the schema owner, may write it. The service that answers requests
 * can only read rewards.
 *
 * <p>A reward in the configuration is added or updated. One that has been dropped from it is
 * made inactive and kept, because redemptions already made refer to it.
 */
@Component
@Profile(AppProfiles.MIGRATE)
public class CatalogSetup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CatalogSetup.class);

    private final CatalogRepository catalog;
    private final LoyaltyProperties properties;

    public CatalogSetup(CatalogRepository catalog, LoyaltyProperties properties) {
        this.catalog = catalog;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (RewardDefinition reward : properties.rewards()) {
            catalog.applyReward(reward.code(), reward.name(), reward.costPoints(), reward.redeemable());
        }
        int retired = catalog.retireRewardsOtherThan(
                properties.rewards().stream().map(RewardDefinition::code).toList());
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.CATALOG_APPLIED)
                .addKeyValue(LogFields.REWARDS_CONFIGURED, properties.rewards().size())
                .addKeyValue(LogFields.REWARDS_RETIRED, retired)
                .log("Reward catalog applied from the program's configuration");
    }
}
