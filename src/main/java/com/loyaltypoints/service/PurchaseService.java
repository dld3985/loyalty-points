package com.loyaltypoints.service;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.CurrencyPolicy;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PointsCalculator;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.PurchaseRepository;
import com.loyaltypoints.repository.PurchaseRepository.PurchaseRow;
import com.loyaltypoints.service.PointsAccount.Earned;
import com.loyaltypoints.service.Results.PolicyRef;
import com.loyaltypoints.service.Results.PurchaseResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseService {

    private static final Logger log = LoggerFactory.getLogger(PurchaseService.class);

    private final PurchaseRepository purchases;
    private final PointsAccount account;
    private final CurrencyPolicy currency;
    private final PointsCalculator calculator;
    private final TimeSource time;
    private final Duration futurePurchaseTolerance;

    public PurchaseService(
            PurchaseRepository purchases,
            PointsAccount account,
            CurrencyPolicy currency,
            PointsCalculator calculator,
            TimeSource time,
            LoyaltyProperties properties) {
        this.purchases = purchases;
        this.account = account;
        this.currency = currency;
        this.calculator = calculator;
        this.time = time;
        this.futurePurchaseTolerance = properties.limits().futurePurchaseTolerance();
    }

    /**
     * Records a purchase and the points it earns in one transaction. The purchase id is the
     * idempotency key: repeating the same purchase returns the original result and earns nothing more.
     */
    @Transactional
    public PurchaseResult record(
            String customerIdInput,
            String purchaseIdInput,
            BigDecimal amount,
            String currencyCode,
            Instant occurredAtInput) {
        String customerId = Identifiers.customerId(customerIdInput);
        String purchaseId = Identifiers.purchaseId(purchaseIdInput);
        long amountMinor = currency.toMinorUnits(amount, currencyCode);
        // TODO(FW-02): this is read before the customer's lock is taken; a redemption and a
        // refund read it after. A purchase kept waiting for the lock is stamped with when it
        // arrived, which can be earlier than a change that committed before it.
        Instant now = time.now();
        Instant occurredAt = occurredAtInput == null ? null : occurredAtInput.truncatedTo(ChronoUnit.MICROS);
        if (occurredAt != null && occurredAt.isAfter(now.plus(futurePurchaseTolerance))) {
            throw LoyaltyException.invalid("occurredAt", "must not be in the future");
        }
        long points = calculator.pointsFor(amountMinor);

        account.lockCreatingIfNew(customerId, now);
        Optional<Long> inserted = purchases.insertIfAbsent(
                purchaseId, customerId, amountMinor, currency.code(), occurredAt, now, points, calculator.ruleId());
        if (inserted.isEmpty()) {
            return replay(purchaseId, customerId, amountMinor, occurredAt);
        }

        Earned earned = null;
        long appliedToDebt = 0;
        if (points > 0) {
            earned = account.earn(customerId, inserted.get(), points, now);
            // Points earned while the customer owes points from a refund go to that debt first.
            appliedToDebt = account.settleDebt(customerId, now);
        }
        // TODO(FW-03): this event, like the redemption's and the refund's, is written before the
        // transaction commits. If the commit fails it stays in the log, followed by the failure.
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.PURCHASE_RECORDED)
                .addKeyValue(LogFields.PURCHASE_ID, purchaseId)
                .addKeyValue(LogFields.POINTS, points)
                .log("Purchase recorded");
        return new PurchaseResult(
                purchaseId,
                customerId,
                currency.toMajorUnits(amountMinor),
                currency.code(),
                points,
                calculator.ruleId(),
                now,
                earned == null ? null : earned.expiresAt(),
                earned == null ? null : earned.policy(),
                appliedToDebt,
                false);
    }

    private PurchaseResult replay(String purchaseId, String customerId, long amountMinor, Instant occurredAt) {
        PurchaseRow existing = purchases
                .findByPurchaseId(purchaseId)
                .orElseThrow(() -> new IllegalStateException("Purchase vanished after conflict: " + purchaseId));
        boolean same = existing.customerId().equals(customerId)
                && existing.amountMinor() == amountMinor
                && existing.currency().equals(currency.code())
                && Objects.equals(existing.occurredAt(), occurredAt);
        if (!same) {
            throw new LoyaltyException(
                    ErrorCode.PURCHASE_CONFLICT,
                    "Purchase " + purchaseId + " was already recorded with different details");
        }
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.PURCHASE_REPLAYED)
                .addKeyValue(LogFields.PURCHASE_ID, purchaseId)
                .log("Purchase replayed");
        Instant expiresAt = null;
        PolicyRef policyRef = null;
        if (existing.grantExpiresAt() != null) {
            expiresAt = account.expiryOf(
                    new OpenGrant(0, existing.pointsEarned(), existing.recordedAt(), existing.grantExpiresAt()));
            policyRef = new PolicyRef(
                    existing.policyCode(), existing.policyVersion(), existing.policyZone(), existing.monthEndRule());
        }
        return new PurchaseResult(
                existing.purchaseId(),
                existing.customerId(),
                currency.toMajorUnits(existing.amountMinor()),
                existing.currency(),
                existing.pointsEarned(),
                existing.earnRule(),
                existing.recordedAt(),
                expiresAt,
                policyRef,
                existing.grantId() == null ? 0 : account.repaidFrom(existing.grantId()),
                true);
    }
}
