package com.loyaltypoints.repository;

import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Append-only journal of every change to a customer's points. The application role cannot update or delete it. */
@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void appendEarn(String customerId, long points, long purchaseRef, Instant now) {
        append(customerId, "EARN", points, purchaseRef, null, null, now);
    }

    public void appendRedeem(String customerId, long points, long redemptionRef, Instant now) {
        append(customerId, "REDEEM", -points, null, redemptionRef, null, now);
    }

    /** The whole of what a refund reversed, including any part that became debt. */
    public void appendRefund(String customerId, long points, long purchaseRef, long refundRef, Instant now) {
        append(customerId, "REFUND", -points, purchaseRef, null, refundRef, now);
    }

    private void append(
            String customerId,
            String type,
            long signedPoints,
            Long purchaseRef,
            Long redemptionRef,
            Long refundRef,
            Instant now) {
        jdbc.sql("""
                INSERT INTO ledger_entry (customer_id, entry_type, points, purchase_ref, redemption_ref, refund_ref,
                                          created_at)
                VALUES (:customerId, :type, :points, :purchaseRef, :redemptionRef, :refundRef, :now)
                """)
                .param("customerId", customerId)
                .param("type", type)
                .param("points", signedPoints)
                .param("purchaseRef", purchaseRef, java.sql.Types.BIGINT)
                .param("redemptionRef", redemptionRef, java.sql.Types.BIGINT)
                .param("refundRef", refundRef, java.sql.Types.BIGINT)
                .param("now", Db.ts(now))
                .update();
    }
}
