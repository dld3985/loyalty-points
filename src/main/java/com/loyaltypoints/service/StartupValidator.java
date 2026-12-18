package com.loyaltypoints.service;

import com.loyaltypoints.config.AppProfiles;
import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.domain.PointsLedgerRules;
import com.loyaltypoints.logging.LogFields;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Refuses to start serving requests if the configured expiry policy is not usable. */
@Component
@Profile("!" + AppProfiles.MIGRATE)
public class StartupValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupValidator.class);

    private final RulesInForce rules;
    private final LoyaltyProperties properties;

    public StartupValidator(RulesInForce rules, LoyaltyProperties properties) {
        this.rules = rules;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        PointsLedgerRules active = rules.get();
        log.atInfo()
                .addKeyValue(LogFields.CURRENCY, properties.currency())
                .addKeyValue(LogFields.EXPIRY_POLICY, active.currentPolicy().code())
                .addKeyValue(
                        LogFields.EXPIRY_POLICY_VERSION, active.currentPolicy().version())
                .addKeyValue(LogFields.EXPIRY_ZONE, active.calculator().zone().getId())
                .addKeyValue(
                        LogFields.EXPIRY_MONTH_END_RULE, active.calculator().monthEndRule())
                .addKeyValue(LogFields.EXPIRY_POLICY_CHANGE_MODE, active.mode())
                .log("Loyalty rules validated");
        if (properties.demo().customerList()) {
            log.warn("The customer list is ENABLED (loyalty.demo.customer-list=true): "
                    + "any caller can list every customer id. Local demonstration only.");
        }
    }
}
