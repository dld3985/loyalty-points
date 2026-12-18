package com.loyaltypoints.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.TestApp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the service's database role cannot do. SEC-06. */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class DatabasePrivilegesIT {

    private final TestApp app = TestApp.shared();

    private final Http api = app.http();

    @Test
    @DisplayName("SEC-06 the service's database role cannot change structure, delete anything, or rewrite history")
    void applicationRoleIsLeastPrivilege() {
        JdbcClient asApp = TestApp.appJdbc();
        String customer = TestApp.unique("sec-role");
        api.earn(customer, TestApp.unique("order"), "10.00");

        List<String> forbidden = List.of(
                "CREATE TABLE loyalty.evil (id int)",
                "DROP TABLE ledger_entry",
                "ALTER TABLE reward ADD COLUMN evil int",
                "TRUNCATE ledger_entry",
                "DELETE FROM ledger_entry",
                "DELETE FROM purchase",
                "DELETE FROM point_grant",
                "DELETE FROM customer",
                "UPDATE ledger_entry SET points = 1000000",
                "UPDATE purchase SET amount_minor = 1",
                "UPDATE point_grant SET points = 1000000",
                "UPDATE point_grant SET expires_at = now() + interval '100 years'",
                "UPDATE reward SET cost_points = 1",
                "INSERT INTO reward (code, name, cost_points) VALUES ('free-everything', 'x', 1)",
                "UPDATE expiry_policy SET period_amount = 1200",
                "UPDATE redemption SET points_spent = 1",
                "UPDATE refund SET points_to_debt = 0",
                "DELETE FROM refund",
                "UPDATE debt_entry SET points = -1000000",
                "DELETE FROM debt_entry",
                "SELECT * FROM flyway_schema_history",
                "CREATE ROLE evil",
                "COPY customer TO PROGRAM 'id'");
        for (String sql : forbidden) {
            assertThatThrownBy(() -> asApp.sql(sql).update())
                    .as(sql)
                    .rootCause()
                    .isInstanceOfSatisfying(
                            java.sql.SQLException.class,
                            // 42501 = insufficient_privilege
                            e -> assertThat(e.getSQLState()).as(sql).isEqualTo("42501"));
        }
        // What the service legitimately needs still works.
        assertThat(asApp.sql("SELECT count(*) FROM reward WHERE code = 'free-coffee'")
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
        assertThat(asApp.sql("SELECT current_setting('statement_timeout')")
                        .query(String.class)
                        .single())
                .isEqualTo("10s");
    }
}
