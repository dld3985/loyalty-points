package com.loyaltypoints.service;

import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PointsLedgerRules;
import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.CustomerRepository;
import com.loyaltypoints.repository.DebtRepository;
import com.loyaltypoints.repository.GrantRepository;
import com.loyaltypoints.repository.LedgerRepository;
import com.loyaltypoints.service.Results.PolicyRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * One customer's points, as every operation that touches them sees them: the lock, the
 * grants, the journal and the debt. Purchases, redemptions and refunds each decide what
 * should happen; this is the one place that makes it happen, so the three cannot disagree
 * about how points are held.
 *
 * <p>Everything that changes points is called inside the caller's transaction, after
 * {@link #lock} or {@link #lockCreatingIfNew}.
 */
@Component
class PointsAccount {

    private static final Logger log = LoggerFactory.getLogger(PointsAccount.class);

    /** What a purchase's points were given: when they expire, and under which rule. */
    record Earned(Instant expiresAt, PolicyRef policy) {}

    private final CustomerRepository customers;
    private final GrantRepository grants;
    private final LedgerRepository ledger;
    private final DebtRepository debts;
    private final RulesInForce rules;

    PointsAccount(
            CustomerRepository customers,
            GrantRepository grants,
            LedgerRepository ledger,
            DebtRepository debts,
            RulesInForce rules) {
        this.customers = customers;
        this.grants = grants;
        this.ledger = ledger;
        this.debts = debts;
        this.rules = rules;
    }

    boolean exists(String customerId) {
        return customers.exists(customerId);
    }

    /**
     * Takes the customer's lock for the rest of the transaction, so two changes to one
     * customer's points can never interleave. False if there is no such customer.
     */
    boolean lock(String customerId) {
        return customers.lock(customerId);
    }

    /** The same, for a purchase: a customer exists from their first one. */
    void lockCreatingIfNew(String customerId, Instant now) {
        customers.ensureExists(customerId, now);
        customers.lock(customerId);
    }

    /** Grants with points left that have not expired, closest to expiry first. */
    List<UsableGrant> usable(String customerId, Instant now) {
        PointsLedgerRules active = rules.get();
        // Under PROSPECTIVE the stored expiry is authoritative, so the database can skip expired grants.
        Instant storedExpiryAfter = active.mode() == PolicyChangeMode.PROSPECTIVE ? now : null;
        return active.usableAt(grants.findOpen(customerId, storedExpiryAfter), now);
    }

    long available(String customerId, Instant now) {
        return PointsLedgerRules.total(usable(customerId, now));
    }

    long owed(String customerId) {
        return debts.outstanding(customerId);
    }

    /** Records the points a purchase earned: a grant with its expiry, and an entry in the journal. */
    Earned earn(String customerId, long purchaseRef, long points, Instant now) {
        PointsLedgerRules active = rules.get();
        Instant expiresAt = active.expiryForNewGrant(now);
        String zone = active.calculator().zone().getId();
        MonthEndRule monthEndRule = active.calculator().monthEndRule();
        grants.insert(customerId, purchaseRef, points, now, expiresAt, active.currentPolicy(), zone, monthEndRule);
        ledger.appendEarn(customerId, points, purchaseRef, now);
        return new Earned(
                expiresAt,
                new PolicyRef(
                        active.currentPolicy().code(), active.currentPolicy().version(), zone, monthEndRule.name()));
    }

    /** Takes points out of one grant. Who took them is for the caller to record. */
    void take(long grantId, long points) {
        grants.consume(grantId, points);
    }

    void journalRedemption(String customerId, long points, long redemptionRef, Instant now) {
        ledger.appendRedeem(customerId, points, redemptionRef, now);
    }

    /** The whole of what a refund reversed, including any part that became debt. */
    void journalRefund(String customerId, long points, long purchaseRef, long refundRef, Instant now) {
        ledger.appendRefund(customerId, points, purchaseRef, refundRef, now);
    }

    void owe(String customerId, long points, long refundRef, Instant now) {
        debts.appendOwed(customerId, points, refundRef, now);
    }

    /**
     * Pays off what the customer owes from whatever points they have, closest to expiry
     * first. Run in every transaction that changes a customer's points, so that points
     * earned while in debt go to the debt before they can be spent.
     *
     * @return the points applied to the debt; zero when nothing is owed or nothing is available
     */
    long settleDebt(String customerId, Instant now) {
        long owed = debts.outstanding(customerId);
        if (owed <= 0) {
            return 0;
        }
        long repaid = 0;
        for (Allocation allocation : PointsLedgerRules.take(usable(customerId, now), owed)) {
            grants.consume(allocation.grantId(), allocation.points());
            debts.appendRepaid(customerId, allocation.points(), allocation.grantId(), now);
            repaid += allocation.points();
        }
        if (repaid > 0) {
            log.atInfo()
                    .addKeyValue(LogFields.EVENT, LogFields.Events.DEBT_REPAID)
                    .addKeyValue(LogFields.POINTS, repaid)
                    .addKeyValue(LogFields.DEBT_POINTS, owed - repaid)
                    .log("Debt repaid from available points");
        }
        return repaid;
    }

    /** The grant a purchase earned, whether or not anything is left in it. Empty if it earned no points. */
    Optional<OpenGrant> grantOf(long purchaseRef) {
        return grants.findByPurchaseRef(purchaseRef);
    }

    /** Points of one grant that went to paying off debt. */
    long repaidFrom(long grantId) {
        return debts.repaidFrom(grantId);
    }

    /** The expiry in force for a grant: the stored one, or the current policy's if expiry is recomputed. */
    Instant expiryOf(OpenGrant grant) {
        return rules.get().effectiveExpiry(grant);
    }

    boolean hasExpired(OpenGrant grant, Instant now) {
        return !now.isBefore(expiryOf(grant));
    }
}
