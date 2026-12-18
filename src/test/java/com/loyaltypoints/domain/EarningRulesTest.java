package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class EarningRulesTest {

    private final CurrencyPolicy usd = new CurrencyPolicy("USD", new BigDecimal("1000000.00"));
    private final PointsCalculator calculator = new PointsCalculator(usd, 1);

    @ParameterizedTest(name = "{0} USD earns {1} points")
    @DisplayName("AC-01/AC-02 one point per whole dollar, rounded down per purchase")
    @CsvSource({"0.01,0", "0.99,0", "1.00,1", "1.99,1", "50.99,50", "100,100", "1000000.00,1000000"})
    void floorsPerPurchase(String amount, long expectedPoints) {
        long minor = usd.toMinorUnits(new BigDecimal(amount), "USD");
        assertThat(calculator.pointsFor(minor)).isEqualTo(expectedPoints);
    }

    @Test
    @DisplayName("AC-01 the amount is kept exactly, in minor units, and the rule is identifiable")
    void keepsExactAmountAndNamesTheRule() {
        assertThat(usd.toMinorUnits(new BigDecimal("50.99"), "USD")).isEqualTo(5099);
        assertThat(usd.toMinorUnits(new BigDecimal("50.990"), "USD")).isEqualTo(5099);
        assertThat(usd.toMajorUnits(5099)).isEqualByComparingTo("50.99");
        assertThat(calculator.ruleId()).isEqualTo("FLOOR_PER_PURCHASE/1-per-USD/v1");
    }

    @Test
    @DisplayName("Rounding is per purchase: two purchases of 0.99 earn nothing, one of 1.98 earns 1")
    void roundingIsNotPooledAcrossPurchases() {
        assertThat(calculator.pointsFor(99) + calculator.pointsFor(99)).isZero();
        assertThat(calculator.pointsFor(198)).isEqualTo(1);
    }

    @Test
    @DisplayName("The currency is configuration: a zero-decimal currency and a different rate work unchanged")
    void currencyAndRateAreConfigurable() {
        CurrencyPolicy jpy = new CurrencyPolicy("JPY", new BigDecimal("100000000"));
        assertThat(jpy.toMinorUnits(new BigDecimal("1500"), "JPY")).isEqualTo(1500);
        assertThat(new PointsCalculator(jpy, 1).pointsFor(1500)).isEqualTo(1500);
        assertThat(new PointsCalculator(usd, 2).pointsFor(5099)).isEqualTo(100);
        assertThatThrownBy(() -> jpy.toMinorUnits(new BigDecimal("1500.5"), "JPY"))
                .isInstanceOf(LoyaltyException.class);
    }

    @ParameterizedTest
    @DisplayName("AC-05 a purchase in any other currency is refused, never converted")
    @ValueSource(strings = {"EUR", "usd", "US", "", "USDX"})
    void refusesOtherCurrencies(String currency) {
        assertThatThrownBy(() -> usd.toMinorUnits(new BigDecimal("10.00"), currency))
                .isInstanceOfSatisfying(
                        LoyaltyException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CURRENCY_NOT_SUPPORTED));
    }

    @ParameterizedTest
    @DisplayName("AC-06 invalid amounts are refused: zero, negative, too precise, too large, absurd exponents")
    @ValueSource(
            strings = {"0", "0.00", "-1", "-0.01", "1.001", "0.999", "1000000.01", "1e7", "1e999999999", "1e-999999999"
            })
    void refusesInvalidAmounts(String amount) {
        assertThatThrownBy(() -> usd.toMinorUnits(new BigDecimal(amount), "USD"))
                .isInstanceOfSatisfying(
                        LoyaltyException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("AC-06 a missing amount is refused")
    void refusesMissingAmount() {
        assertThatThrownBy(() -> usd.toMinorUnits(null, "USD")).isInstanceOf(LoyaltyException.class);
    }

    @Test
    @DisplayName("AC-18 invalid currency or limit configuration is refused at construction")
    void refusesInvalidConfiguration() {
        assertThatThrownBy(() -> new CurrencyPolicy("NOPE", BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CurrencyPolicy("USD", BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PointsCalculator(usd, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
