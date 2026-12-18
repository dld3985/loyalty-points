package com.loyaltypoints.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.jdbc.core.simple.JdbcClient;

/** What it means for one customer's stored points to add up. Checked in the database, not through the API. */
public final class Books {

    private Books() {}

    /**
     * Every grant's remaining points are what it was granted less what redemptions, refunds and
     * debt repayments took from it; each redemption and refund is fully explained by its
     * allocations; the signed journal equals points held less points owed; and the journal is
     * exactly what the purchases, redemptions and refunds would rebuild.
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
        assertThat(db.sql("""
                WITH stored AS (
                    SELECT entry_type, points, purchase_ref, redemption_ref, refund_ref, created_at
                    FROM ledger_entry WHERE customer_id = :c),
                rebuilt AS (
                    SELECT 'EARN' AS entry_type, points_earned AS points, id AS purchase_ref,
                           NULL::bigint AS redemption_ref, NULL::bigint AS refund_ref, recorded_at AS created_at
                    FROM purchase WHERE customer_id = :c AND points_earned > 0
                    UNION ALL
                    SELECT 'REDEEM', -points_spent, NULL, id, NULL, created_at
                    FROM redemption WHERE customer_id = :c
                    UNION ALL
                    SELECT 'REFUND', -points_reversed, purchase_ref, NULL, id, created_at
                    FROM refund WHERE customer_id = :c AND points_reversed > 0)
                SELECT (SELECT count(*) FROM (SELECT * FROM stored EXCEPT ALL SELECT * FROM rebuilt) a)
                     + (SELECT count(*) FROM (SELECT * FROM rebuilt EXCEPT ALL SELECT * FROM stored) b)
                """).param("c", customer).query(Long.class).single())
                .as("journal entries that the purchases, redemptions and refunds do not rebuild, or the reverse")
                .isZero();
    }
}
