package com.loyaltypoints.repository;

import com.loyaltypoints.domain.ExpiryPolicy;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only reference data: the reward catalog and the expiry offerings. */
@Repository
public class CatalogRepository {

    public record RewardRow(String code, String name, long costPoints, boolean active) {}

    private static final RowMapper<RewardRow> REWARD = (rs, rowNum) -> new RewardRow(
            rs.getString("code"), rs.getString("name"), rs.getLong("cost_points"), rs.getBoolean("active"));

    private final JdbcClient jdbc;

    public CatalogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<RewardRow> findActiveRewards() {
        return jdbc.sql("SELECT code, name, cost_points, active FROM reward WHERE active ORDER BY cost_points, code")
                .query(REWARD)
                .list();
    }

    public Optional<RewardRow> findReward(String code) {
        return jdbc.sql("SELECT code, name, cost_points, active FROM reward WHERE code = :code")
                .param("code", code)
                .query(REWARD)
                .optional();
    }

    /** Adds a reward, or brings one that exists into line. Needs the schema owner: the service's role cannot. */
    public void applyReward(String code, String name, long costPoints, boolean active) {
        jdbc.sql("""
                INSERT INTO reward (code, name, cost_points, active) VALUES (:code, :name, :costPoints, :active)
                ON CONFLICT (code) DO UPDATE
                SET name = EXCLUDED.name, cost_points = EXCLUDED.cost_points, active = EXCLUDED.active
                """)
                .param("code", code)
                .param("name", name)
                .param("costPoints", costPoints)
                .param("active", active)
                .update();
    }

    /** Makes inactive every reward not among those given. None is deleted: redemptions refer to them. */
    public int retireRewardsOtherThan(List<String> codes) {
        if (codes.isEmpty()) {
            return jdbc.sql("UPDATE reward SET active = false WHERE active").update();
        }
        return jdbc.sql("UPDATE reward SET active = false WHERE active AND code NOT IN (:codes)")
                .param("codes", codes)
                .update();
    }

    public Optional<ExpiryPolicy> findActiveExpiryPolicy(String code) {
        return jdbc.sql("""
                SELECT code, version, period_unit, period_amount, boundary
                FROM expiry_policy WHERE code = :code AND active
                """)
                .param("code", code)
                .query((rs, rowNum) -> new ExpiryPolicy(
                        rs.getString("code"),
                        rs.getInt("version"),
                        ExpiryPolicy.PeriodUnit.valueOf(rs.getString("period_unit")),
                        rs.getInt("period_amount"),
                        ExpiryPolicy.Boundary.valueOf(rs.getString("boundary"))))
                .optional();
    }
}
