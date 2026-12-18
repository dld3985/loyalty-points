package com.loyaltypoints.repository;

import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Append-only record of points a customer owes after a refund, and of what later paid it off. */
@Repository
public class DebtRepository {

    private final JdbcClient jdbc;

    public DebtRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** What the customer owes now. Never negative: repayments are capped at what is owed. */
    public long outstanding(String customerId) {
        return jdbc.sql("SELECT COALESCE(sum(points), 0) FROM debt_entry WHERE customer_id = :customerId")
                .param("customerId", customerId)
                .query(Long.class)
                .single();
    }

    public void appendOwed(String customerId, long points, long refundRef, Instant now) {
        append(customerId, points, refundRef, null, now);
    }

    public void appendRepaid(String customerId, long points, long grantRef, Instant now) {
        append(customerId, -points, null, grantRef, now);
    }

    /** Points of one grant that went to paying off debt. */
    public long repaidFrom(long grantRef) {
        return jdbc.sql("SELECT COALESCE(-sum(points), 0) FROM debt_entry WHERE grant_ref = :grantRef")
                .param("grantRef", grantRef)
                .query(Long.class)
                .single();
    }

    private void append(String customerId, long signedPoints, Long refundRef, Long grantRef, Instant now) {
        jdbc.sql("""
                INSERT INTO debt_entry (customer_id, points, refund_ref, grant_ref, created_at)
                VALUES (:customerId, :points, :refundRef, :grantRef, :now)
                """)
                .param("customerId", customerId)
                .param("points", signedPoints)
                .param("refundRef", refundRef, java.sql.Types.BIGINT)
                .param("grantRef", grantRef, java.sql.Types.BIGINT)
                .param("now", Db.ts(now))
                .update();
    }
}
