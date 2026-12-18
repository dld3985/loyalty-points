package com.loyaltypoints.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RedemptionRepository {

    public record RedemptionRow(
            long id,
            String customerId,
            String rewardCode,
            long pointsSpent,
            String idempotencyKey,
            Instant createdAt) {}

    public record AllocationRow(long grantId, long points, Instant grantExpiresAt) {}

    private final JdbcClient jdbc;

    public RedemptionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<RedemptionRow> findByIdempotencyKey(String customerId, String idempotencyKey) {
        return jdbc.sql("""
                SELECT id, customer_id, reward_code, points_spent, idempotency_key, created_at
                FROM redemption WHERE customer_id = :customerId AND idempotency_key = :key
                """)
                .param("customerId", customerId)
                .param("key", idempotencyKey)
                .query((rs, rowNum) -> new RedemptionRow(
                        rs.getLong("id"),
                        rs.getString("customer_id"),
                        rs.getString("reward_code"),
                        rs.getLong("points_spent"),
                        rs.getString("idempotency_key"),
                        Db.instant(rs, "created_at")))
                .optional();
    }

    public long insert(String customerId, String rewardCode, long pointsSpent, String idempotencyKey, Instant now) {
        return jdbc.sql("""
                INSERT INTO redemption (customer_id, reward_code, points_spent, idempotency_key, created_at)
                VALUES (:customerId, :rewardCode, :pointsSpent, :key, :now)
                RETURNING id
                """)
                .param("customerId", customerId)
                .param("rewardCode", rewardCode)
                .param("pointsSpent", pointsSpent)
                .param("key", idempotencyKey)
                .param("now", Db.ts(now))
                .query(Long.class)
                .single();
    }

    public void insertAllocation(long redemptionId, long grantId, long points) {
        jdbc.sql("""
                INSERT INTO redemption_allocation (redemption_id, grant_id, points)
                VALUES (:redemptionId, :grantId, :points)
                """)
                .param("redemptionId", redemptionId)
                .param("grantId", grantId)
                .param("points", points)
                .update();
    }

    public List<AllocationRow> findAllocations(long redemptionId) {
        return jdbc.sql("""
                SELECT a.grant_id, a.points, g.expires_at
                FROM redemption_allocation a JOIN point_grant g ON g.id = a.grant_id
                WHERE a.redemption_id = :redemptionId
                ORDER BY g.expires_at, a.grant_id
                """)
                .param("redemptionId", redemptionId)
                .query((rs, rowNum) ->
                        new AllocationRow(rs.getLong("grant_id"), rs.getLong("points"), Db.instant(rs, "expires_at")))
                .list();
    }
}
