package com.loyaltypoints.repository;

import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PurchaseRepository {

    /** A stored purchase with the grant it produced, if it earned any points. */
    public record PurchaseRow(
            long id,
            String purchaseId,
            String customerId,
            long amountMinor,
            String currency,
            Instant occurredAt,
            Instant recordedAt,
            long pointsEarned,
            String earnRule,
            Long grantId,
            Instant grantExpiresAt,
            String policyCode,
            Integer policyVersion,
            String policyZone,
            String monthEndRule) {}

    private final JdbcClient jdbc;

    public PurchaseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns the new row id, or empty when this purchase id has already been recorded. */
    public Optional<Long> insertIfAbsent(
            String purchaseId,
            String customerId,
            long amountMinor,
            String currency,
            Instant occurredAt,
            Instant recordedAt,
            long pointsEarned,
            String earnRule) {
        return jdbc.sql("""
                INSERT INTO purchase (purchase_id, customer_id, amount_minor, currency, occurred_at,
                                      recorded_at, points_earned, earn_rule)
                VALUES (:purchaseId, :customerId, :amountMinor, :currency, :occurredAt,
                        :recordedAt, :pointsEarned, :earnRule)
                ON CONFLICT (purchase_id) DO NOTHING
                RETURNING id
                """)
                .param("purchaseId", purchaseId)
                .param("customerId", customerId)
                .param("amountMinor", amountMinor)
                .param("currency", currency)
                .param("occurredAt", Db.ts(occurredAt))
                .param("recordedAt", Db.ts(recordedAt))
                .param("pointsEarned", pointsEarned)
                .param("earnRule", earnRule)
                .query(Long.class)
                .optional();
    }

    /**
     * Points earned by this customer's purchases recorded after the given instant, less what
     * refunds of those purchases reversed. This is what a tier is decided from.
     */
    public long netPointsEarnedSince(String customerId, Instant after) {
        return jdbc.sql("""
                SELECT COALESCE(sum(p.points_earned), 0) - COALESCE((
                           SELECT sum(r.points_reversed)
                           FROM refund r JOIN purchase rp ON rp.id = r.purchase_ref
                           WHERE r.customer_id = :customerId AND rp.recorded_at > :after), 0)
                FROM purchase p
                WHERE p.customer_id = :customerId AND p.recorded_at > :after
                """)
                .param("customerId", customerId)
                .param("after", Db.ts(after))
                .query(Long.class)
                .single();
    }

    public Optional<PurchaseRow> findByPurchaseId(String purchaseId) {
        return jdbc.sql("""
                SELECT p.id, p.purchase_id, p.customer_id, p.amount_minor, p.currency, p.occurred_at,
                       p.recorded_at, p.points_earned, p.earn_rule,
                       g.id AS grant_id, g.expires_at, g.policy_code, g.policy_version, g.policy_zone,
                       g.month_end_rule
                FROM purchase p
                LEFT JOIN point_grant g ON g.purchase_ref = p.id
                WHERE p.purchase_id = :purchaseId
                """)
                .param("purchaseId", purchaseId)
                .query((rs, rowNum) -> new PurchaseRow(
                        rs.getLong("id"),
                        rs.getString("purchase_id"),
                        rs.getString("customer_id"),
                        rs.getLong("amount_minor"),
                        rs.getString("currency").trim(),
                        Db.instant(rs, "occurred_at"),
                        Db.instant(rs, "recorded_at"),
                        rs.getLong("points_earned"),
                        rs.getString("earn_rule"),
                        rs.getObject("grant_id", Long.class),
                        Db.instant(rs, "expires_at"),
                        rs.getString("policy_code"),
                        rs.getObject("policy_version", Integer.class),
                        rs.getString("policy_zone"),
                        rs.getString("month_end_rule")))
                .optional();
    }
}
