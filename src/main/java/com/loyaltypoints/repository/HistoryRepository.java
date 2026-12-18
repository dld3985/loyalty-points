package com.loyaltypoints.repository;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * What is stored for one customer, read back newest first. Every query here only reads, takes
 * the customer, a cursor (rows with a lower id than it) and how many rows to return.
 */
@Repository
public class HistoryRepository {

    /** A purchase with what refunds have taken from it so far. */
    public record PurchaseHistoryRow(
            long id,
            String purchaseId,
            long amountMinor,
            String currency,
            Instant occurredAt,
            Instant recordedAt,
            long pointsEarned,
            String earnRule,
            long refundedMinor,
            long pointsReversed) {}

    /** A grant of points, with where the points no longer in it went. */
    public record GrantHistoryRow(
            long id,
            String purchaseId,
            long points,
            long remainingPoints,
            Instant earnedAt,
            Instant expiresAt,
            String policyCode,
            int policyVersion,
            String policyZone,
            String monthEndRule,
            long redeemed,
            long refunded,
            long repaidDebt) {}

    public record RedemptionHistoryRow(
            long id, String rewardCode, long pointsSpent, String idempotencyKey, Instant createdAt) {}

    public record RefundHistoryRow(
            long id,
            String refundId,
            String purchaseId,
            long amountMinor,
            String currency,
            long pointsReversed,
            long pointsFromPurchase,
            long pointsExpired,
            long pointsFromOther,
            long pointsToDebt,
            Instant createdAt) {}

    /** Points that one redemption or refund ({@code ownerId}) took from one grant. */
    public record TakenRow(long ownerId, long grantId, long points, Instant grantEarnedAt, Instant grantExpiresAt) {}

    /** Positive: owed after {@code refundId}. Negative: paid off by the grant {@code repaidByPurchaseId} earned. */
    public record DebtRow(
            long id, long points, String refundId, Long grantId, String repaidByPurchaseId, Instant createdAt) {}

    /** A journal entry with the purchase, redemption or refund behind it. */
    public record JournalRow(
            long id,
            String type,
            long points,
            Instant createdAt,
            String purchaseId,
            Long purchaseAmountMinor,
            String purchaseCurrency,
            Long redemptionId,
            String rewardCode,
            String rewardName,
            String refundId,
            Long refundAmountMinor) {}

    private final JdbcClient jdbc;

    public HistoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<PurchaseHistoryRow> purchases(String customerId, long before, int limit) {
        return page("""
                SELECT p.id, p.purchase_id, p.amount_minor, p.currency, p.occurred_at, p.recorded_at,
                       p.points_earned, p.earn_rule,
                       COALESCE(r.refunded_minor, 0) AS refunded_minor,
                       COALESCE(r.points_reversed, 0) AS points_reversed
                FROM purchase p
                LEFT JOIN LATERAL (SELECT sum(amount_minor) AS refunded_minor, sum(points_reversed) AS points_reversed
                                   FROM refund WHERE purchase_ref = p.id) r ON true
                WHERE p.customer_id = :customerId AND p.id < :before
                ORDER BY p.id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> new PurchaseHistoryRow(
                        rs.getLong("id"),
                        rs.getString("purchase_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency").trim(),
                        Db.instant(rs, "occurred_at"),
                        Db.instant(rs, "recorded_at"),
                        rs.getLong("points_earned"),
                        rs.getString("earn_rule"),
                        rs.getLong("refunded_minor"),
                        rs.getLong("points_reversed")))
                .list();
    }

    public List<GrantHistoryRow> grants(String customerId, long before, int limit) {
        return page("""
                SELECT g.id, p.purchase_id, g.points, g.remaining_points, g.earned_at, g.expires_at,
                       g.policy_code, g.policy_version, g.policy_zone, g.month_end_rule,
                       COALESCE((SELECT sum(a.points) FROM redemption_allocation a WHERE a.grant_id = g.id), 0)
                           AS redeemed,
                       COALESCE((SELECT sum(a.points) FROM refund_allocation a WHERE a.grant_id = g.id), 0)
                           AS refunded,
                       COALESCE((SELECT -sum(d.points) FROM debt_entry d WHERE d.grant_ref = g.id), 0)
                           AS repaid_debt
                FROM point_grant g JOIN purchase p ON p.id = g.purchase_ref
                WHERE g.customer_id = :customerId AND g.id < :before
                ORDER BY g.id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> new GrantHistoryRow(
                        rs.getLong("id"),
                        rs.getString("purchase_id"),
                        rs.getLong("points"),
                        rs.getLong("remaining_points"),
                        Db.instant(rs, "earned_at"),
                        Db.instant(rs, "expires_at"),
                        rs.getString("policy_code"),
                        rs.getInt("policy_version"),
                        rs.getString("policy_zone"),
                        rs.getString("month_end_rule"),
                        rs.getLong("redeemed"),
                        rs.getLong("refunded"),
                        rs.getLong("repaid_debt")))
                .list();
    }

    public List<RedemptionHistoryRow> redemptions(String customerId, long before, int limit) {
        return page("""
                SELECT id, reward_code, points_spent, idempotency_key, created_at
                FROM redemption
                WHERE customer_id = :customerId AND id < :before
                ORDER BY id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> new RedemptionHistoryRow(
                        rs.getLong("id"),
                        rs.getString("reward_code"),
                        rs.getLong("points_spent"),
                        rs.getString("idempotency_key"),
                        Db.instant(rs, "created_at")))
                .list();
    }

    public List<RefundHistoryRow> refunds(String customerId, long before, int limit) {
        return page("""
                SELECT r.id, r.refund_id, p.purchase_id, r.amount_minor, p.currency, r.points_reversed,
                       r.points_from_purchase, r.points_expired, r.points_from_other, r.points_to_debt,
                       r.created_at
                FROM refund r JOIN purchase p ON p.id = r.purchase_ref
                WHERE r.customer_id = :customerId AND r.id < :before
                ORDER BY r.id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> new RefundHistoryRow(
                        rs.getLong("id"),
                        rs.getString("refund_id"),
                        rs.getString("purchase_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency").trim(),
                        rs.getLong("points_reversed"),
                        rs.getLong("points_from_purchase"),
                        rs.getLong("points_expired"),
                        rs.getLong("points_from_other"),
                        rs.getLong("points_to_debt"),
                        Db.instant(rs, "created_at")))
                .list();
    }

    /** The grants the given redemptions drew from, closest to expiry first within each redemption. */
    public List<TakenRow> takenByRedemptions(List<Long> redemptionIds) {
        return taken("""
                SELECT a.redemption_id AS owner_id, a.grant_id, a.points, g.earned_at, g.expires_at
                FROM redemption_allocation a JOIN point_grant g ON g.id = a.grant_id
                WHERE a.redemption_id IN (:ids)
                ORDER BY a.redemption_id, g.expires_at, a.grant_id
                """, redemptionIds);
    }

    /** The grants the given refunds took points from. */
    public List<TakenRow> takenByRefunds(List<Long> refundRefs) {
        return taken("""
                SELECT a.refund_ref AS owner_id, a.grant_id, a.points, g.earned_at, g.expires_at
                FROM refund_allocation a JOIN point_grant g ON g.id = a.grant_id
                WHERE a.refund_ref IN (:ids)
                ORDER BY a.refund_ref, g.expires_at, a.grant_id
                """, refundRefs);
    }

    public List<DebtRow> debtEntries(String customerId, long before, int limit) {
        return page("""
                SELECT d.id, d.points, r.refund_id, d.grant_ref, p.purchase_id AS repaid_by_purchase, d.created_at
                FROM debt_entry d
                LEFT JOIN refund r ON r.id = d.refund_ref
                LEFT JOIN point_grant g ON g.id = d.grant_ref
                LEFT JOIN purchase p ON p.id = g.purchase_ref
                WHERE d.customer_id = :customerId AND d.id < :before
                ORDER BY d.id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> new DebtRow(
                        rs.getLong("id"),
                        rs.getLong("points"),
                        rs.getString("refund_id"),
                        rs.getObject("grant_ref", Long.class),
                        rs.getString("repaid_by_purchase"),
                        Db.instant(rs, "created_at")))
                .list();
    }

    public List<JournalRow> journal(String customerId, long before, int limit) {
        return page("""
                SELECT l.id, l.entry_type, l.points, l.created_at,
                       p.purchase_id, p.amount_minor AS purchase_amount_minor, p.currency AS purchase_currency,
                       l.redemption_ref, d.reward_code, w.name AS reward_name,
                       r.refund_id, r.amount_minor AS refund_amount_minor
                FROM ledger_entry l
                LEFT JOIN purchase p ON p.id = l.purchase_ref
                LEFT JOIN redemption d ON d.id = l.redemption_ref
                LEFT JOIN reward w ON w.code = d.reward_code
                LEFT JOIN refund r ON r.id = l.refund_ref
                WHERE l.customer_id = :customerId AND l.id < :before
                ORDER BY l.id DESC LIMIT :limit
                """, customerId, before, limit)
                .query((rs, rowNum) -> {
                    String currency = rs.getString("purchase_currency");
                    return new JournalRow(
                            rs.getLong("id"),
                            rs.getString("entry_type"),
                            rs.getLong("points"),
                            Db.instant(rs, "created_at"),
                            rs.getString("purchase_id"),
                            rs.getObject("purchase_amount_minor", Long.class),
                            currency == null ? null : currency.trim(),
                            rs.getObject("redemption_ref", Long.class),
                            rs.getString("reward_code"),
                            rs.getString("reward_name"),
                            rs.getString("refund_id"),
                            rs.getObject("refund_amount_minor", Long.class));
                })
                .list();
    }

    private JdbcClient.StatementSpec page(String sql, String customerId, long before, int limit) {
        return jdbc.sql(sql)
                .param("customerId", customerId)
                .param("before", before)
                .param("limit", limit);
    }

    private List<TakenRow> taken(String sql, List<Long> ownerIds) {
        if (ownerIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(sql)
                .param("ids", ownerIds)
                .query((rs, rowNum) -> new TakenRow(
                        rs.getLong("owner_id"),
                        rs.getLong("grant_id"),
                        rs.getLong("points"),
                        Db.instant(rs, "earned_at"),
                        Db.instant(rs, "expires_at")))
                .list();
    }
}
