package com.loyaltypoints.service;

import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.CurrencyPolicy;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PointsCalculator;
import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.domain.RefundRules;
import com.loyaltypoints.domain.RefundRules.Reversal;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.PurchaseRepository;
import com.loyaltypoints.repository.PurchaseRepository.PurchaseRow;
import com.loyaltypoints.repository.RefundRepository;
import com.loyaltypoints.repository.RefundRepository.RefundRow;
import com.loyaltypoints.repository.RefundRepository.RefundTotalsRow;
import com.loyaltypoints.service.Results.RefundBreakdown;
import com.loyaltypoints.service.Results.RefundResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final PurchaseRepository purchases;
    private final RefundRepository refunds;
    private final PointsAccount account;
    private final CurrencyPolicy currency;
    private final PointsCalculator calculator;
    private final TimeSource time;

    public RefundService(
            PurchaseRepository purchases,
            RefundRepository refunds,
            PointsAccount account,
            CurrencyPolicy currency,
            PointsCalculator calculator,
            TimeSource time) {
        this.purchases = purchases;
        this.refunds = refunds;
        this.account = account;
        this.currency = currency;
        this.calculator = calculator;
        this.time = time;
    }

    /**
     * Refunds all or part of a purchase and takes back the points it no longer earns, in one
     * transaction under the customer's lock. The refund id is the idempotency key: repeating
     * the same refund returns the original result and reverses nothing more.
     * The order in which points are found is {@link RefundRules}'.
     */
    @Transactional
    public RefundResult refund(
            String customerIdInput,
            String purchaseIdInput,
            String refundIdInput,
            BigDecimal amount,
            String currencyCode) {
        String customerId = Identifiers.customerId(customerIdInput);
        String purchaseId = Identifiers.purchaseId(purchaseIdInput);
        String refundId = Identifiers.refundId(refundIdInput);
        long amountMinor = currency.toMinorUnits(amount, currencyCode);

        if (!account.lock(customerId)) {
            throw LoyaltyException.customerNotFound(customerId);
        }
        Instant now = time.now();
        PurchaseRow purchase = purchaseOf(customerId, purchaseId);
        Optional<RefundRow> previous = refunds.findByRefundId(refundId);
        if (previous.isPresent()) {
            return replay(previous.get(), customerId, purchase, amountMinor, now);
        }

        account.settleDebt(customerId, now);
        RefundTotalsRow earlier = refunds.totalsForPurchase(purchase.id());
        requireRefundable(purchase, earlier, amountMinor);
        long reversed = RefundRules.pointsToReverse(
                calculator,
                purchase.amountMinor(),
                earlier.refundedMinor(),
                amountMinor,
                purchase.pointsEarned() - earlier.pointsReversed());

        Optional<OpenGrant> own = account.grantOf(purchase.id());
        Reversal reversal = reversalOf(customerId, own, reversed, now);
        record(refundId, customerId, purchase, amountMinor, own, reversal, now);

        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.REFUND_RECORDED)
                .addKeyValue(LogFields.REFUND_ID, refundId)
                .addKeyValue(LogFields.PURCHASE_ID, purchaseId)
                .addKeyValue(LogFields.POINTS, reversal.reversed())
                .addKeyValue(LogFields.DEBT_POINTS, reversal.toDebt())
                .log("Refund recorded");
        return result(
                refundId,
                purchase,
                customerId,
                amountMinor,
                earlier.refundedMinor() + amountMinor,
                new RefundBreakdown(
                        reversal.fromPurchase(), reversal.alreadyExpired(), reversal.fromOther(), reversal.toDebt()),
                now,
                now,
                false);
    }

    /** A purchase that belongs to someone else is reported exactly like one that does not exist. */
    private PurchaseRow purchaseOf(String customerId, String purchaseId) {
        return purchases
                .findByPurchaseId(purchaseId)
                .filter(purchase -> purchase.customerId().equals(customerId))
                .orElseThrow(() -> new LoyaltyException(
                        ErrorCode.PURCHASE_NOT_FOUND, "No purchase " + purchaseId + " for this customer"));
    }

    private void requireRefundable(PurchaseRow purchase, RefundTotalsRow earlier, long amountMinor) {
        long refundable = purchase.amountMinor() - earlier.refundedMinor();
        if (amountMinor > refundable) {
            throw new LoyaltyException(
                    ErrorCode.REFUND_EXCEEDS_PURCHASE,
                    "At most " + currency.toMajorUnits(refundable).toPlainString() + " " + currency.code()
                            + " of purchase " + purchase.purchaseId() + " is left to refund",
                    Map.of("refundableAmount", currency.toMajorUnits(refundable)));
        }
    }

    /** Decides where the reversed points come from. Changes nothing. */
    private Reversal reversalOf(String customerId, Optional<OpenGrant> own, long reversed, Instant now) {
        long ownRemaining = own.map(OpenGrant::remainingPoints).orElse(0L);
        boolean ownExpired = own.map(grant -> account.hasExpired(grant, now)).orElse(false);
        List<UsableGrant> others = account.usable(customerId, now).stream()
                .filter(grant -> own.isEmpty() || grant.id() != own.get().id())
                .toList();
        return RefundRules.settle(reversed, ownRemaining, ownExpired, others);
    }

    /** Stores the refund and everything that follows from it: grants, allocations, journal, debt. */
    private void record(
            String refundId,
            String customerId,
            PurchaseRow purchase,
            long amountMinor,
            Optional<OpenGrant> own,
            Reversal reversal,
            Instant now) {
        long refundRef = refunds.insertIfAbsent(
                        refundId,
                        customerId,
                        purchase.id(),
                        amountMinor,
                        reversal.reversed(),
                        reversal.fromPurchase(),
                        reversal.alreadyExpired(),
                        reversal.fromOther(),
                        reversal.toDebt(),
                        now)
                // Only another customer's request can have taken this id since it was looked up.
                .orElseThrow(RefundService::conflict);
        long fromOwnGrant = reversal.fromPurchase() + reversal.alreadyExpired();
        if (fromOwnGrant > 0) {
            take(refundRef, own.orElseThrow().id(), fromOwnGrant);
        }
        for (Allocation allocation : reversal.fromOtherPoints()) {
            take(refundRef, allocation.grantId(), allocation.points());
        }
        if (reversal.reversed() > 0) {
            account.journalRefund(customerId, reversal.reversed(), purchase.id(), refundRef, now);
        }
        if (reversal.toDebt() > 0) {
            account.owe(customerId, reversal.toDebt(), refundRef, now);
        }
    }

    private void take(long refundRef, long grantId, long points) {
        account.take(grantId, points);
        refunds.insertAllocation(refundRef, grantId, points);
    }

    private RefundResult replay(
            RefundRow previous, String customerId, PurchaseRow purchase, long amountMinor, Instant now) {
        boolean same = previous.customerId().equals(customerId)
                && previous.purchaseRef() == purchase.id()
                && previous.amountMinor() == amountMinor;
        if (!same) {
            throw conflict();
        }
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.REFUND_REPLAYED)
                .addKeyValue(LogFields.REFUND_ID, previous.refundId())
                .addKeyValue(LogFields.PURCHASE_ID, purchase.purchaseId())
                .log("Refund replayed");
        return result(
                previous.refundId(),
                purchase,
                customerId,
                previous.amountMinor(),
                refunds.totalsForPurchase(purchase.id()).refundedMinor(),
                new RefundBreakdown(
                        previous.pointsFromPurchase(),
                        previous.pointsExpired(),
                        previous.pointsFromOther(),
                        previous.pointsToDebt()),
                previous.createdAt(),
                now,
                true);
    }

    private RefundResult result(
            String refundId,
            PurchaseRow purchase,
            String customerId,
            long amountMinor,
            long refundedTotalMinor,
            RefundBreakdown breakdown,
            Instant refundedAt,
            Instant now,
            boolean replayed) {
        long reversed = breakdown.fromThisPurchase()
                + breakdown.alreadyExpired()
                + breakdown.fromOtherPoints()
                + breakdown.addedToDebt();
        return new RefundResult(
                refundId,
                purchase.purchaseId(),
                customerId,
                currency.toMajorUnits(amountMinor),
                purchase.currency(),
                currency.toMajorUnits(refundedTotalMinor),
                currency.toMajorUnits(purchase.amountMinor()),
                reversed,
                breakdown,
                account.available(customerId, now),
                account.owed(customerId),
                refundedAt,
                replayed);
    }

    private static LoyaltyException conflict() {
        return new LoyaltyException(
                ErrorCode.REFUND_CONFLICT, "This refund id was already used for a different refund");
    }
}
