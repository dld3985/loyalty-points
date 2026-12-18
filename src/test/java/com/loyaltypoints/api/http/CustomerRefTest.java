package com.loyaltypoints.api.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The reference that stands in for a customer id in logs. */
class CustomerRefTest {

    private static final String KEY = "unit-test-key-0123456789abcdefghijklmnop";

    @Test
    @DisplayName(
            "AC-23 a customer reference is the documented keyed hash: reproducible outside the service, and different under another key")
    void customerRefIsTheDocumentedKeyedHash() {
        CustomerRef ref = new CustomerRef(KEY);

        // Expected values computed independently: HMAC-SHA-256 of the id, first 12 bytes, lower-case hex.
        assertThat(ref.of("alice")).isEqualTo("d767a20aeba3326b9811d1c4");
        assertThat(ref.of("cust-000123")).isEqualTo("f43280c2598bc4e91e3dc031");
        assertThat(new CustomerRef(KEY + "-rotated").of("alice")).isNotEqualTo(ref.of("alice"));
    }

    @Test
    @DisplayName(
            "AC-18 a missing or short customer-reference key is refused with a message naming the setting, never the value")
    void weakCustomerRefKeyIsRefused() {
        assertThatThrownBy(() -> new CustomerRef(null)).hasMessageContaining("loyalty.logging.customer-ref-key");
        assertThatThrownBy(() -> new CustomerRef("a-key-that-is-too-short"))
                .hasMessageContaining("loyalty.logging.customer-ref-key")
                .hasMessageNotContaining("a-key-that-is-too-short");
    }
}
