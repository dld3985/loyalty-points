package com.loyaltypoints.repository;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CustomerRepository {

    public record CustomerRow(String customerId, Instant createdAt) {}

    private final JdbcClient jdbc;

    public CustomerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void ensureExists(String customerId, Instant now) {
        jdbc.sql("""
                INSERT INTO customer (customer_id, created_at) VALUES (:id, :now)
                ON CONFLICT (customer_id) DO NOTHING
                """).param("id", customerId).param("now", Db.ts(now)).update();
    }

    /**
     * Takes the customer's row lock for the rest of the transaction, so that two changes to
     * the same customer's points can never interleave. Returns false if the customer is unknown.
     */
    public boolean lock(String customerId) {
        return jdbc.sql("UPDATE customer SET version = version + 1 WHERE customer_id = :id")
                        .param("id", customerId)
                        .update()
                == 1;
    }

    /** Customers in id order, starting after the given id; the empty string starts from the first. */
    public List<CustomerRow> listAfter(String customerId, int limit) {
        return jdbc.sql("""
                SELECT customer_id, created_at FROM customer
                WHERE customer_id > :after
                ORDER BY customer_id LIMIT :limit
                """)
                .param("after", customerId)
                .param("limit", limit)
                .query((rs, rowNum) -> new CustomerRow(rs.getString("customer_id"), Db.instant(rs, "created_at")))
                .list();
    }

    public boolean exists(String customerId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM customer WHERE customer_id = :id)")
                .param("id", customerId)
                .query(Boolean.class)
                .single();
    }
}
