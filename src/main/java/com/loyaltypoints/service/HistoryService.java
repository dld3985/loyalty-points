package com.loyaltypoints.service;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.CurrencyPolicy;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.Paging;
import com.loyaltypoints.repository.CustomerRepository;
import com.loyaltypoints.repository.CustomerRepository.CustomerRow;
import com.loyaltypoints.repository.HistoryRepository;
import com.loyaltypoints.repository.HistoryRepository.DebtRow;
import com.loyaltypoints.repository.HistoryRepository.GrantHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.JournalRow;
import com.loyaltypoints.repository.HistoryRepository.PurchaseHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.RedemptionHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.RefundHistoryRow;
import com.loyaltypoints.repository.HistoryRepository.TakenRow;
import com.loyaltypoints.service.History.ActivityView;
import com.loyaltypoints.service.History.CustomerPage;
import com.loyaltypoints.service.History.CustomerView;
import com.loyaltypoints.service.History.DebtChange;
import com.loyaltypoints.service.History.DebtView;
import com.loyaltypoints.service.History.GrantStatus;
import com.loyaltypoints.service.History.GrantView;
import com.loyaltypoints.service.History.LedgerView;
import com.loyaltypoints.service.History.Page;
import com.loyaltypoints.service.History.PurchaseSource;
import com.loyaltypoints.service.History.PurchaseView;
import com.loyaltypoints.service.History.RedemptionSource;
import com.loyaltypoints.service.History.RedemptionView;
import com.loyaltypoints.service.History.RefundSource;
import com.loyaltypoints.service.History.RefundView;
import com.loyaltypoints.service.Results.AllocationView;
import com.loyaltypoints.service.Results.PolicyRef;
import com.loyaltypoints.service.Results.RefundBreakdown;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only views of what is recorded: a customer's purchases, grants of points, redemptions,
 * refunds, debt and journal. They change nothing and take no lock, so a view read while a
 * purchase or redemption is in flight shows the customer as they were before it.
 */
@Service
public class HistoryService {

    private final CustomerRepository customers;
    private final HistoryRepository history;
    private final CurrencyPolicy currency;
    private final RulesInForce rules;
    private final LoyaltyProperties properties;
    private final TimeSource time;

    public HistoryService(
            CustomerRepository customers,
            HistoryRepository history,
            CurrencyPolicy currency,
            RulesInForce rules,
            LoyaltyProperties properties,
            TimeSource time) {
        this.customers = customers;
        this.history = history;
        this.currency = currency;
        this.rules = rules;
        this.properties = properties;
        this.time = time;
    }

    /**
     * Every customer id, in id order. Off unless the deployment switches it on: it lets a
     * caller enumerate customers, which no customer-facing API should. When it is off the
     * route answers with the same document as one that does not exist.
     */
    @Transactional(readOnly = true)
    public CustomerPage customers(String limitInput, String afterInput) {
        if (!properties.demo().customerList()) {
            throw new LoyaltyException(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.title());
        }
        int limit = Paging.limit(limitInput);
        String after = afterInput == null ? "" : Identifiers.customerIdCursor(afterInput);
        List<CustomerRow> rows = customers.listAfter(after, limit + 1);
        List<CustomerRow> kept = rows.size() > limit ? rows.subList(0, limit) : rows;
        return new CustomerPage(
                time.now(),
                kept.stream()
                        .map(row -> new CustomerView(row.customerId(), row.createdAt()))
                        .toList(),
                rows.size() > limit ? kept.get(kept.size() - 1).customerId() : null);
    }

    @Transactional(readOnly = true)
    public Page<PurchaseView> purchases(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        return scope.page(
                history.purchases(scope.customerId(), scope.before(), scope.fetchSize()),
                PurchaseHistoryRow::id,
                p -> new PurchaseView(
                        p.purchaseId(),
                        currency.toMajorUnits(p.amountMinor()),
                        p.currency(),
                        p.occurredAt(),
                        p.recordedAt(),
                        p.pointsEarned(),
                        p.earnRule(),
                        currency.toMajorUnits(p.refundedMinor()),
                        p.pointsReversed()));
    }

    /** The customer's grants of points, each with what is left in it and where the rest went. */
    @Transactional(readOnly = true)
    public Page<GrantView> grants(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        return scope.page(
                history.grants(scope.customerId(), scope.before(), scope.fetchSize()), GrantHistoryRow::id, grant -> {
                    Instant expiresAt = effectiveExpiry(grant.id(), grant.earnedAt(), grant.expiresAt());
                    return new GrantView(
                            grant.id(),
                            grant.purchaseId(),
                            grant.points(),
                            grant.remainingPoints(),
                            status(grant.remainingPoints(), expiresAt, scope.asOf()),
                            grant.redeemed(),
                            grant.refunded(),
                            grant.repaidDebt(),
                            grant.earnedAt(),
                            expiresAt,
                            new PolicyRef(
                                    grant.policyCode(),
                                    grant.policyVersion(),
                                    grant.policyZone(),
                                    grant.monthEndRule()));
                });
    }

    @Transactional(readOnly = true)
    public Page<RedemptionView> redemptions(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        List<RedemptionHistoryRow> rows = history.redemptions(scope.customerId(), scope.before(), scope.fetchSize());
        Map<Long, List<AllocationView>> taken = allocations(history.takenByRedemptions(
                scope.kept(rows).stream().map(RedemptionHistoryRow::id).toList()));
        return scope.page(
                rows,
                RedemptionHistoryRow::id,
                r -> new RedemptionView(
                        r.id(),
                        r.rewardCode(),
                        r.pointsSpent(),
                        r.idempotencyKey(),
                        r.createdAt(),
                        taken.getOrDefault(r.id(), List.of())));
    }

    @Transactional(readOnly = true)
    public Page<RefundView> refunds(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        List<RefundHistoryRow> rows = history.refunds(scope.customerId(), scope.before(), scope.fetchSize());
        Map<Long, List<AllocationView>> taken = allocations(history.takenByRefunds(
                scope.kept(rows).stream().map(RefundHistoryRow::id).toList()));
        return scope.page(
                rows,
                RefundHistoryRow::id,
                r -> new RefundView(
                        r.refundId(),
                        r.purchaseId(),
                        currency.toMajorUnits(r.amountMinor()),
                        r.currency(),
                        r.pointsReversed(),
                        new RefundBreakdown(
                                r.pointsFromPurchase(), r.pointsExpired(), r.pointsFromOther(), r.pointsToDebt()),
                        r.createdAt(),
                        taken.getOrDefault(r.id(), List.of())));
    }

    /** What the customer came to owe and what paid it off. The sum of the points is what is owed now. */
    @Transactional(readOnly = true)
    public Page<DebtView> debt(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        return scope.page(
                history.debtEntries(scope.customerId(), scope.before(), scope.fetchSize()),
                DebtRow::id,
                d -> new DebtView(
                        d.id(),
                        d.points() > 0 ? DebtChange.OWED : DebtChange.REPAID,
                        d.points(),
                        d.refundId(),
                        d.grantId(),
                        d.repaidByPurchaseId(),
                        d.createdAt()));
    }

    /** The journal as stored: one signed entry for each time points were earned, spent or reversed. */
    @Transactional(readOnly = true)
    public Page<LedgerView> ledger(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        return scope.page(
                history.journal(scope.customerId(), scope.before(), scope.fetchSize()),
                JournalRow::id,
                j -> new LedgerView(
                        j.id(), j.type(), j.points(), j.purchaseId(), j.redemptionId(), j.refundId(), j.createdAt()));
    }

    /** The same journal, each entry with the purchase, reward or refund behind it and a sentence saying so. */
    @Transactional(readOnly = true)
    public Page<ActivityView> activity(String customerId, String limit, String before) {
        Scope scope = scope(customerId, limit, before);
        return scope.page(
                history.journal(scope.customerId(), scope.before(), scope.fetchSize()), JournalRow::id, this::activity);
    }

    private ActivityView activity(JournalRow j) {
        PurchaseSource purchase = j.purchaseId() == null
                ? null
                : new PurchaseSource(
                        j.purchaseId(), currency.toMajorUnits(j.purchaseAmountMinor()), j.purchaseCurrency());
        RedemptionSource redemption = j.redemptionId() == null
                ? null
                : new RedemptionSource(j.redemptionId(), j.rewardCode(), j.rewardName());
        RefundSource refund = j.refundId() == null
                ? null
                : new RefundSource(j.refundId(), currency.toMajorUnits(j.refundAmountMinor()), j.purchaseCurrency());
        return new ActivityView(
                j.id(),
                j.type(),
                j.points(),
                j.createdAt(),
                describe(j, purchase, redemption, refund),
                purchase,
                redemption,
                refund);
    }

    private static String describe(
            JournalRow j, PurchaseSource purchase, RedemptionSource redemption, RefundSource refund) {
        String points = Math.abs(j.points()) + (Math.abs(j.points()) == 1 ? " point" : " points");
        if (refund != null && purchase != null) {
            return "Refund " + refund.refundId() + " of " + refund.amount().toPlainString() + " " + refund.currency()
                    + " on purchase " + purchase.purchaseId() + " reversed " + points;
        }
        if (redemption != null) {
            return "Spent " + points + " on " + redemption.rewardName() + " (" + redemption.rewardCode() + ")";
        }
        if (purchase != null) {
            return "Earned " + points + " on purchase " + purchase.purchaseId() + " ("
                    + purchase.amount().toPlainString() + " " + purchase.currency() + ")";
        }
        return j.type() + " of " + points;
    }

    private Instant effectiveExpiry(long grantId, Instant earnedAt, Instant storedExpiresAt) {
        return rules.get().effectiveExpiry(new OpenGrant(grantId, 0, earnedAt, storedExpiresAt));
    }

    private static GrantStatus status(long remainingPoints, Instant expiresAt, Instant now) {
        if (remainingPoints == 0) {
            return GrantStatus.USED_UP;
        }
        return now.isBefore(expiresAt) ? GrantStatus.AVAILABLE : GrantStatus.EXPIRED;
    }

    private Map<Long, List<AllocationView>> allocations(List<TakenRow> taken) {
        return taken.stream()
                .collect(Collectors.groupingBy(
                        TakenRow::ownerId,
                        Collectors.mapping(
                                t -> new AllocationView(
                                        t.grantId(),
                                        t.points(),
                                        effectiveExpiry(t.grantId(), t.grantEarnedAt(), t.grantExpiresAt())),
                                Collectors.toList())));
    }

    private Scope scope(String customerIdInput, String limit, String before) {
        String customerId = Identifiers.customerId(customerIdInput);
        Paging paging = Paging.of(limit, before);
        if (!customers.exists(customerId)) {
            throw LoyaltyException.customerNotFound(customerId);
        }
        return new Scope(customerId, paging, time.now());
    }

    /** One validated request for a page of one customer's history. */
    private record Scope(String customerId, Paging paging, Instant asOf) {

        long before() {
            return paging.before();
        }

        int fetchSize() {
            return paging.fetchSize();
        }

        /** The rows that belong on this page: all but the extra one fetched to see whether more follow. */
        <R> List<R> kept(List<R> rows) {
            return rows.size() > paging.limit() ? rows.subList(0, paging.limit()) : rows;
        }

        <R, V> Page<V> page(List<R> rows, ToLongFunction<R> id, Function<R, V> view) {
            List<R> kept = kept(rows);
            Long nextBefore = rows.size() > paging.limit() ? id.applyAsLong(kept.get(kept.size() - 1)) : null;
            return new Page<>(customerId, asOf, kept.stream().map(view).toList(), nextBefore);
        }
    }
}
