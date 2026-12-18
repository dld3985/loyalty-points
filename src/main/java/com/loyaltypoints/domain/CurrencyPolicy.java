package com.loyaltypoints.domain;

import java.math.BigDecimal;
import java.util.Currency;

/**
 * The single currency a deployment accepts. Amounts are held as integer minor units
 * (cents for USD); nothing is ever converted between currencies.
 *
 * <p>Extension point: supporting several currencies means replacing this one policy with a
 * lookup per currency code. Callers only depend on {@link #toMinorUnits}.
 */
public final class CurrencyPolicy {

    /** Amounts are held as a whole number of minor units; this many whole digits are sure to fit. */
    private static final int MAX_WHOLE_DIGITS = 15;

    /** More decimal places than any currency has. An input beyond it is refused before any arithmetic. */
    private static final int MAX_DECIMAL_PLACES_READ = 30;

    private final Currency currency;
    private final int fractionDigits;
    private final BigDecimal maxAmount;

    public CurrencyPolicy(String currencyCode, BigDecimal maxAmount) {
        try {
            this.currency = Currency.getInstance(currencyCode);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("loyalty.currency must be an ISO 4217 code, got: " + currencyCode);
        }
        this.fractionDigits = currency.getDefaultFractionDigits();
        if (fractionDigits < 0) {
            throw new IllegalArgumentException("loyalty.currency has no minor unit: " + currencyCode);
        }
        if (maxAmount == null
                || maxAmount.signum() <= 0
                || maxAmount.precision() - maxAmount.scale() > MAX_WHOLE_DIGITS) {
            throw new IllegalArgumentException(
                    "loyalty.limits.max-purchase-amount must be positive and below 10^" + MAX_WHOLE_DIGITS);
        }
        this.maxAmount = maxAmount;
    }

    public String code() {
        return currency.getCurrencyCode();
    }

    /** Minor units in one whole currency unit: 100 for USD, 1 for JPY. */
    public long minorUnitsPerUnit() {
        return BigDecimal.TEN.pow(fractionDigits).longValueExact();
    }

    public BigDecimal toMajorUnits(long amountMinor) {
        return BigDecimal.valueOf(amountMinor, fractionDigits);
    }

    public long toMinorUnits(BigDecimal amount, String currencyCode) {
        if (currencyCode == null || !code().equals(currencyCode)) {
            throw new LoyaltyException(
                    ErrorCode.CURRENCY_NOT_SUPPORTED, "This deployment accepts purchases in " + code() + " only");
        }
        if (amount == null) {
            throw LoyaltyException.invalid("amount", "is required");
        }
        // Range is checked before any scale arithmetic so an input such as 1e999999999 stays cheap.
        if (amount.signum() <= 0) {
            throw LoyaltyException.invalid("amount", "must be greater than zero");
        }
        if (amount.compareTo(maxAmount) > 0) {
            throw LoyaltyException.invalid("amount", "must not exceed " + maxAmount.toPlainString());
        }
        if (amount.scale() > MAX_DECIMAL_PLACES_READ) {
            throw LoyaltyException.invalid("amount", "has too many decimal places");
        }
        try {
            return amount.movePointRight(fractionDigits).longValueExact();
        } catch (ArithmeticException e) {
            throw LoyaltyException.invalid(
                    "amount", "must have at most " + fractionDigits + " decimal places for " + code());
        }
    }
}
