package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What a caller may send as an identifier, a page size or a cursor, checked before anything is done with it. */
class InputRulesTest {

    @ParameterizedTest
    @DisplayName("AC-06 well-formed identifiers are accepted")
    @ValueSource(strings = {"alice", "cust-000123", "A.b_c-9", "x"})
    void acceptsValidCustomerIds(String id) {
        assertThat(Identifiers.customerId(id)).isEqualTo(id);
    }

    @ParameterizedTest
    @DisplayName(
            "AC-06/SEC-01 identifiers with spaces, quotes, slashes, control characters or excess length are refused")
    @ValueSource(
            strings = {
                "",
                " ",
                "a b",
                "alice'; DROP TABLE customer;--",
                "a/b",
                "../etc",
                "a\nb",
                "é",
                "a%00b",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            })
    void refusesInvalidCustomerIds(String id) {
        assertThatThrownBy(() -> Identifiers.customerId(id))
                .isInstanceOfSatisfying(
                        LoyaltyException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("AC-12 a missing idempotency key has its own error code")
    void missingIdempotencyKey() {
        assertThatThrownBy(() -> Identifiers.idempotencyKey(null))
                .isInstanceOfSatisfying(
                        LoyaltyException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REQUIRED));
        assertThatThrownBy(() -> Identifiers.idempotencyKey("has space"))
                .isInstanceOfSatisfying(
                        LoyaltyException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(Identifiers.idempotencyKey("req:2026-12-17.1")).isEqualTo("req:2026-12-17.1");
    }

    @Test
    @DisplayName("AC-34 a history is read 50 at a time unless asked otherwise, 200 at most, and from the newest")
    void pagingDefaultsAndBounds() {
        assertThat(Paging.of(null, null)).isEqualTo(new Paging(50, Long.MAX_VALUE));
        assertThat(Paging.of("1", "17")).isEqualTo(new Paging(1, 17));
        assertThat(Paging.of("200", null).fetchSize()).isEqualTo(201);
    }

    @ParameterizedTest
    @DisplayName("AC-34 a page size or cursor that is not a whole number in range is refused, naming the field")
    @CsvSource({
        "limit,0,",
        "limit,201,",
        "limit,-1,",
        "limit,ten,",
        "limit,'',",
        "limit,1.5,",
        "limit,99999999999999999999999999,",
        "before,,0",
        "before,,-5",
        "before,,latest",
        "before,,''",
        "before,,12345678901234567890"
    })
    void refusesInvalidPaging(String field, String limit, String before) {
        assertThatThrownBy(() -> Paging.of(limit, before)).isInstanceOfSatisfying(LoyaltyException.class, e -> {
            assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThat(e.violations())
                    .singleElement()
                    .satisfies(v -> assertThat(v.field()).isEqualTo(field));
        });
    }

    @Test
    @DisplayName("AC-06 reward codes and purchase ids are validated")
    void otherIdentifiers() {
        assertThat(Identifiers.rewardCode("free-coffee")).isEqualTo("free-coffee");
        assertThat(Identifiers.purchaseId("order-123")).isEqualTo("order-123");
        assertThatThrownBy(() -> Identifiers.rewardCode("Free Coffee")).isInstanceOf(LoyaltyException.class);
        assertThatThrownBy(() -> Identifiers.rewardCode(null)).isInstanceOf(LoyaltyException.class);
        assertThatThrownBy(() -> Identifiers.purchaseId("order 123")).isInstanceOf(LoyaltyException.class);
    }
}
