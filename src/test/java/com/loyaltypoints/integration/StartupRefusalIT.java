package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.support.TestApp;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * What stops the application from starting: a setting that is wrong, a secret that is missing,
 * a feature switched on that is not built. Each is tried on an application of its own.
 */
@Tag("integration")
class StartupRefusalIT {

    @Test
    @DisplayName("AC-18 the application refuses to start with an unknown expiry policy, zone, currency or enum value")
    void invalidConfigurationPreventsStartup() {
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.expiry.default-policy", "NO_SUCH_POLICY")))
                .hasStackTraceContaining("NO_SUCH_POLICY");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.expiry.zone", "Mars/Olympus")))
                .hasStackTraceContaining("loyalty.expiry.zone");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.currency", "NOPE")))
                .hasStackTraceContaining("loyalty.currency");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.expiry.month-end-rule", "SOMETIMES")))
                .hasStackTraceContaining("month-end-rule");
    }

    @Test
    @DisplayName("AC-39 a planned feature that is not built cannot be switched on: the application refuses to start")
    void unbuiltFeaturesCannotBeSwitchedOn() {
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.features.authentication", "true")))
                .hasStackTraceContaining("loyalty.features.authentication is on and no AccessPolicy bean is available");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.features.rate-limiting", "true")))
                .hasStackTraceContaining("loyalty.features.rate-limiting is not built");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.features.program-admin-api", "true")))
                .hasStackTraceContaining("loyalty.features.program-admin-api is not built");
    }

    @Test
    @DisplayName("AC-18 the application refuses to start when the database password is missing or wrong")
    void missingOrWrongSecretPreventsStartup() {
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.db.app-password", TestApp.UNSET)))
                .hasMessageContaining("Missing required configuration")
                .hasMessageContaining("loyalty.db.app-password (LOYALTY_DB_APP_PASSWORD)");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.db.url", TestApp.UNSET)))
                .hasMessageContaining("loyalty.db.url (LOYALTY_DB_URL)");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.logging.customer-ref-key", TestApp.UNSET)))
                .hasMessageContaining("loyalty.logging.customer-ref-key (LOYALTY_LOGGING_CUSTOMER_REF_KEY)");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.logging.customer-ref-key", "too-short-to-be-a-key")))
                .hasStackTraceContaining("loyalty.logging.customer-ref-key must be at least 32 characters");
        assertThatThrownBy(() -> TestApp.start(Map.of("loyalty.db.app-password", "not-the-password")))
                .hasStackTraceContaining("password authentication failed");
    }
}
