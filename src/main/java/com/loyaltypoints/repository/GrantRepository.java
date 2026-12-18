package com.loyaltypoints.repository;

import com.loyaltypoints.domain.ExpiryPolicy;
import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.OpenGrant;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class GrantRepository {

    private final JdbcClient jdbc;

    public GrantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(
            String customerId,
            long purchaseRef,
            long points,
            Instant earnedAt,
            Instant expiresAt,
            ExpiryPolicy policy,
            String zone,
            MonthEndRule monthEndRule) {
        return jdbc.sql("""
                INSERT INTO point_grant (customer_id, purchase_ref, points, remaining_points, earned_at,
                                         expires_at, policy_code, policy_version, policy_zone, month_end_rule)
                VALUES (:customerId, :purchaseRef, :points, :points, :earnedAt,
                        :expiresAt, :policyCode, :policyVersion, :zone, :monthEndRule)
                RETURNING id
                """)
                .param("customerId", customerId)
                .param("purchaseRef", purchaseRef)
                .param("points", points)
                .param("earnedAt", Db.ts(earnedAt))
                .param("expiresAt", Db.ts(expiresAt))
                .param("policyCode", policy.code())
                .param("policyVersion", policy.version())
                .param("zone", zone)
                .param("monthEndRule", monthEndRule.name())
                .query(Long.class)
                .single();
    }

    /**
     * Grants with points left. When {@code storedExpiryAfter} is given, grants whose stored
     * expiry has passed are filtered out by the database (served by the partial index).
     */
    public List<OpenGrant> findOpen(String customerId, Instant storedExpiryAfter) {
        String sql = """
                SELECT id, remaining_points, earned_at, expires_at
                FROM point_grant
                WHERE customer_id = :customerId AND remaining_points > 0
                """ + (storedExpiryAfter == null ? "" : " AND expires_at > :after");
        JdbcClient.StatementSpec spec = jdbc.sql(sql).param("customerId", customerId);
        if (storedExpiryAfter != null) {
            spec = spec.param("after", Db.ts(storedExpiryAfter));
        }
        return spec.query((rs, rowNum) -> new OpenGrant(
                        rs.getLong("id"),
                        rs.getLong("remaining_points"),
                        Db.instant(rs, "earned_at"),
                        Db.instant(rs, "expires_at")))
                .list();
    }

    /** The grant a purchase earned, whether or not anything is left in it. Empty if it earned no points. */
    public Optional<OpenGrant> findByPurchaseRef(long purchaseRef) {
        return jdbc.sql("""
                SELECT id, remaining_points, earned_at, expires_at
                FROM point_grant WHERE purchase_ref = :purchaseRef
                """)
                .param("purchaseRef", purchaseRef)
                .query((rs, rowNum) -> new OpenGrant(
                        rs.getLong("id"),
                        rs.getLong("remaining_points"),
                        Db.instant(rs, "earned_at"),
                        Db.instant(rs, "expires_at")))
                .optional();
    }

    public void consume(long grantId, long points) {
        int updated = jdbc.sql("""
                UPDATE point_grant SET remaining_points = remaining_points - :points
                WHERE id = :id AND remaining_points >= :points
                """).param("points", points).param("id", grantId).update();
        if (updated != 1) {
            throw new IllegalStateException("Grant " + grantId + " could not supply " + points + " points");
        }
    }
}
