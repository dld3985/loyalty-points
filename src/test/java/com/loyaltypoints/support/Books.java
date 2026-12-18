package com.loyaltypoints.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.simple.JdbcClient;

/** What it means for one customer's stored points to add up. Checked in the database, not through the API. */
public final class Books {

    private Books() {}

    /**
     * Every grant's remaining points are what it was granted less what redemptions, refunds and
     * debt repayments took from it; each redemption and refund is fully explained by its
     * allocations; and the signed journal equals points held less points owed.
     */
    public static void assertBalanced(JdbcClient db, String customer) {
        assertThat(db.sql("""
                SELECT count(*) FROM point_grant g
                WHERE g.customer_id = :c AND g.remaining_points <> g.points
                    - COALESCE((SELECT sum(a.points) FROM redemption_allocation a WHERE a.grant_id = g.id), 0)
                    - COALESCE((SELECT sum(a.points) FROM refund_allocation a WHERE a.grant_id = g.id), 0)
                    - COALESCE((SELECT -sum(d.points) FROM debt_entry d WHERE d.grant_ref = g.id), 0)
                """).param("c", customer).query(Long.class).single())
                .as("grants whose remaining points are not explained")
                .isZero();
        assertThat(db.sql("""
                SELECT (SELECT COALESCE(sum(points), 0) FROM ledger_entry WHERE customer_id = :c)
                     = (SELECT COALESCE(sum(remaining_points), 0) FROM point_grant WHERE customer_id = :c)
                     - (SELECT COALESCE(sum(points), 0) FROM debt_entry WHERE customer_id = :c)
                """).param("c", customer).query(Boolean.class).single())
                .as("journal total equals points held less points owed")
                .isTrue();
        assertThat(db.sql("""
                SELECT count(*) FROM redemption r WHERE r.customer_id = :c AND r.points_spent <>
                    (SELECT sum(a.points) FROM redemption_allocation a WHERE a.redemption_id = r.id)
                """).param("c", customer).query(Long.class).single())
                .as("redemptions not explained by their allocations")
                .isZero();
        assertThat(db.sql("""
                SELECT count(*) FROM refund r WHERE r.customer_id = :c
                  AND r.points_from_purchase + r.points_expired + r.points_from_other
                      <> COALESCE((SELECT sum(a.points) FROM refund_allocation a WHERE a.refund_ref = r.id), 0)
                """).param("c", customer).query(Long.class).single())
                .as("refunds not explained by their allocations")
                .isZero();
    }
}
