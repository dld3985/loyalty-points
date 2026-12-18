package com.loyaltypoints.repository;

import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RefundRepository {

    /** A stored refund, with the caller's id of the purchase it refunds. */
    public record RefundRow(
            long id,
            String refundId,
            String customerId,
            long purchaseRef,
            String purchaseId,
            long amountMinor,
            long pointsReversed,
            long pointsFromPurchase,
            long pointsExpired,
            long pointsFromOther,
            long pointsToDebt,
            Instant createdAt) {}

    /** What earlier refunds of one purchase add up to. */
    public record RefundTotalsRow(long refundedMinor, long pointsReversed) {}

    private final JdbcClient jdbc;

    public RefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<RefundRow> findByRefundId(String refundId) {
        return jdbc.sql("""
                SELECT r.id, r.refund_id, r.customer_id, r.purchase_ref, p.purchase_id, r.amount_minor,
                       r.points_reversed, r.points_from_purchase, r.points_expired, r.points_from_other,
                       r.points_to_debt, r.created_at
                FROM refund r JOIN purchase p ON p.id = r.purchase_ref
                WHERE r.refund_id = :refundId
                """)
                .param("refundId", refundId)
                .query((rs, rowNum) -> new RefundRow(
                        rs.getLong("id"),
                        rs.getString("refund_id"),
                        rs.getString("customer_id"),
                        rs.getLong("purchase_ref"),
                        rs.getString("purchase_id"),
                        rs.getLong("amount_minor"),
                        rs.getLong("points_reversed"),
                        rs.getLong("points_from_purchase"),
                        rs.getLong("points_expired"),
                        rs.getLong("points_from_other"),
                        rs.getLong("points_to_debt"),
                        Db.instant(rs, "created_at")))
                .optional();
    }

    public RefundTotalsRow totalsForPurchase(long purchaseRef) {
        return jdbc.sql("""
                SELECT COALESCE(sum(amount_minor), 0) AS refunded, COALESCE(sum(points_reversed), 0) AS reversed
                FROM refund WHERE purchase_ref = :purchaseRef
                """)
                .param("purchaseRef", purchaseRef)
                .query((rs, rowNum) -> new RefundTotalsRow(rs.getLong("refunded"), rs.getLong("reversed")))
                .single();
    }

    /** Returns the new row id, or empty when this refund id has already been recorded. */
    public Optional<Long> insertIfAbsent(
            String refundId,
            String customerId,
            long purchaseRef,
            long amountMinor,
            long pointsReversed,
            long pointsFromPurchase,
            long pointsExpired,
            long pointsFromOther,
            long pointsToDebt,
            Instant createdAt) {
        return jdbc.sql("""
                INSERT INTO refund (refund_id, customer_id, purchase_ref, amount_minor, points_reversed,
                                    points_from_purchase, points_expired, points_from_other, points_to_debt,
                                    created_at)
                VALUES (:refundId, :customerId, :purchaseRef, :amountMinor, :pointsReversed,
                        :pointsFromPurchase, :pointsExpired, :pointsFromOther, :pointsToDebt, :createdAt)
                ON CONFLICT (refund_id) DO NOTHING
                RETURNING id
                """)
                .param("refundId", refundId)
                .param("customerId", customerId)
                .param("purchaseRef", purchaseRef)
                .param("amountMinor", amountMinor)
                .param("pointsReversed", pointsReversed)
                .param("pointsFromPurchase", pointsFromPurchase)
                .param("pointsExpired", pointsExpired)
                .param("pointsFromOther", pointsFromOther)
                .param("pointsToDebt", pointsToDebt)
                .param("createdAt", Db.ts(createdAt))
                .query(Long.class)
                .optional();
    }

    public void insertAllocation(long refundRef, long grantId, long points) {
        jdbc.sql("INSERT INTO refund_allocation (refund_ref, grant_id, points) VALUES (:refundRef, :grantId, :points)")
                .param("refundRef", refundRef)
                .param("grantId", grantId)
                .param("points", points)
                .update();
    }
}
