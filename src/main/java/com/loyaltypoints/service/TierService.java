package com.loyaltypoints.service;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.TierRules;
import com.loyaltypoints.domain.TierRules.Standing;
import com.loyaltypoints.repository.CustomerRepository;
import com.loyaltypoints.repository.PurchaseRepository;
import com.loyaltypoints.service.Results.NextTier;
import com.loyaltypoints.service.Results.TierResult;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TierService {

    private final CustomerRepository customers;
    private final PurchaseRepository purchases;
    private final TierRules rules;
    private final LoyaltyProperties properties;
    private final TimeSource time;

    public TierService(
            CustomerRepository customers,
            PurchaseRepository purchases,
            TierRules rules,
            LoyaltyProperties properties,
            TimeSource time) {
        this.customers = customers;
        this.purchases = purchases;
        this.rules = rules;
        this.properties = properties;
        this.time = time;
    }

    /**
     * The customer's tier right now. Like expiry, it is worked out when read: a tier is lost
     * when the purchases behind it leave the window or are refunded, with no job to run.
     */
    @Transactional(readOnly = true)
    public TierResult tier(String customerIdInput) {
        String customerId = Identifiers.customerId(customerIdInput);
        if (!customers.exists(customerId)) {
            throw LoyaltyException.customerNotFound(customerId);
        }
        Instant now = time.now();
        Instant since = TierRules.windowStart(
                now, properties.expiry().zoneId(), properties.tiers().windowMonths());
        Standing standing = rules.standing(purchases.netPointsEarnedSince(customerId, since));
        NextTier next =
                standing.nextTier() == null ? null : new NextTier(standing.nextTier(), standing.pointsToNextTier());
        return new TierResult(customerId, standing.tier(), standing.qualifyingPoints(), since, now, next);
    }
}
