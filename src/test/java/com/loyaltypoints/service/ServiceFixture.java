package com.loyaltypoints.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.config.LoyaltyProperties.Demo;
import com.loyaltypoints.config.LoyaltyProperties.Earn;
import com.loyaltypoints.config.LoyaltyProperties.Expiry;
import com.loyaltypoints.config.LoyaltyProperties.Features;
import com.loyaltypoints.config.LoyaltyProperties.Limits;
import com.loyaltypoints.config.LoyaltyProperties.Program;
import com.loyaltypoints.config.LoyaltyProperties.RewardDefinition;
import com.loyaltypoints.config.LoyaltyProperties.Tiers;
import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.CurrencyPolicy;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.ExpiryCalculator;
import com.loyaltypoints.domain.ExpiryPolicy;
import com.loyaltypoints.domain.ExpiryPolicy.Boundary;
import com.loyaltypoints.domain.ExpiryPolicy.PeriodUnit;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.OpenGrant;
import com.loyaltypoints.domain.PointsCalculator;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.domain.TierRules.Level;
import com.loyaltypoints.repository.CatalogRepository;
import com.loyaltypoints.repository.CustomerRepository;
import com.loyaltypoints.repository.DebtRepository;
import com.loyaltypoints.repository.GrantRepository;
import com.loyaltypoints.repository.HistoryRepository;
import com.loyaltypoints.repository.LedgerRepository;
import com.loyaltypoints.repository.PurchaseRepository;
import com.loyaltypoints.repository.PurchaseRepository.PurchaseRow;
import com.loyaltypoints.repository.RedemptionRepository;
import com.loyaltypoints.repository.RefundRepository;
import com.loyaltypoints.service.Results.PolicyRef;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/**
 * The service layer with the database taken away. Every repository is a stand-in that answers
 * what a test tells it to; everything else (the rules, the currency, the points account) is
 * the real thing.
 *
 * <p>What the database itself does (locks, constraints, the SQL) is tested for real in the
 * integration lane. These tests are about what a service decides to do with what the
 * database tells it, and what it then asks the database to store.
 */
final class ServiceFixture {

    static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    static final Instant EARLIER = Instant.parse("2026-03-01T09:30:00Z");
    /** When points earned at {@link #NOW} expire under {@link #POLICY}: the end of that day, a year on. */
    static final Instant EXPIRES = Instant.parse("2027-06-16T00:00:00Z");

    static final ExpiryPolicy POLICY =
            new ExpiryPolicy("CALENDAR_12M_END_OF_DAY", 1, PeriodUnit.MONTHS, 12, Boundary.END_OF_DAY);
    static final PolicyRef POLICY_REF = new PolicyRef(POLICY.code(), POLICY.version(), "UTC", "CLAMP");
    static final String EARN_RULE = "FLOOR_PER_PURCHASE/1-per-USD/v1";
    /** The limits the service ships with. */
    static final Limits LIMITS = new Limits(new BigDecimal("1000000.00"), 16384, Duration.ofMinutes(5), 1);

    final CustomerRepository customers = mock(CustomerRepository.class);
    final GrantRepository grants = mock(GrantRepository.class);
    final LedgerRepository ledger = mock(LedgerRepository.class);
    final DebtRepository debts = mock(DebtRepository.class);
    final PurchaseRepository purchases = mock(PurchaseRepository.class);
    final RedemptionRepository redemptions = mock(RedemptionRepository.class);
    final RefundRepository refunds = mock(RefundRepository.class);
    final CatalogRepository catalog = mock(CatalogRepository.class);
    final HistoryRepository history = mock(HistoryRepository.class);
    final TimeSource time = mock(TimeSource.class);

    final CurrencyPolicy currency = new CurrencyPolicy("USD", new BigDecimal("1000000.00"));
    final PointsCalculator calculator = new PointsCalculator(currency, 1);
    final LoyaltyProperties properties;
    final RulesInForce rules;
    final PointsAccount account;

    ServiceFixture() {
        this(properties(PolicyChangeMode.PROSPECTIVE, false, List.of()));
    }

    ServiceFixture(LoyaltyProperties properties) {
        this.properties = properties;
        when(time.now()).thenReturn(NOW);
        when(catalog.findActiveExpiryPolicy(POLICY.code())).thenReturn(Optional.of(POLICY));
        this.rules = new RulesInForce(catalog, expiryCalculator(properties), properties);
        this.account = new PointsAccount(customers, grants, ledger, debts, rules);
    }

    /** Built from the configuration, as the application builds it. */
    static ExpiryCalculator expiryCalculator(LoyaltyProperties properties) {
        return new ExpiryCalculator(
                properties.expiry().zoneId(), properties.expiry().monthEndRule());
    }

    static LoyaltyProperties properties(PolicyChangeMode mode, boolean customerList, List<RewardDefinition> rewards) {
        return properties(mode, customerList, rewards, LIMITS);
    }

    static LoyaltyProperties properties(
            PolicyChangeMode mode, boolean customerList, List<RewardDefinition> rewards, Limits limits) {
        return new LoyaltyProperties(
                new Program("Test program"),
                "USD",
                new Earn(1),
                new Expiry(POLICY.code(), "UTC", MonthEndRule.CLAMP, mode),
                new Tiers(12, List.of(new Level("Silver", 500), new Level("Gold", 2000))),
                rewards,
                limits,
                new Features(false, false, false),
                new Demo(customerList, false));
    }

    void customerExists(String customerId) {
        when(customers.exists(customerId)).thenReturn(true);
        when(customers.lock(customerId)).thenReturn(true);
    }

    /** What the database says the customer holds, every time it is asked. */
    void holds(String customerId, OpenGrant... held) {
        when(grants.findOpen(eq(customerId), any())).thenReturn(List.of(held));
    }

    /** What the database says the customer holds the first time it is asked, and from then on. */
    void holds(String customerId, List<OpenGrant> first, List<OpenGrant> afterwards) {
        when(grants.findOpen(eq(customerId), any())).thenReturn(first, afterwards);
    }

    static OpenGrant grant(long id, long remainingPoints, Instant expiresAt) {
        return new OpenGrant(id, remainingPoints, EARLIER, expiresAt);
    }

    /** A purchase as stored, recorded at {@link #EARLIER}. A purchase that earned nothing has no grant. */
    static PurchaseRow purchase(long ref, String purchaseId, String customerId, long amountMinor, Long grantId) {
        boolean earned = grantId != null;
        return new PurchaseRow(
                ref,
                purchaseId,
                customerId,
                amountMinor,
                "USD",
                null,
                EARLIER,
                amountMinor / 100,
                EARN_RULE,
                grantId,
                earned ? EXPIRES : null,
                earned ? POLICY.code() : null,
                earned ? POLICY.version() : null,
                earned ? "UTC" : null,
                earned ? "CLAMP" : null);
    }

    static void assertRefused(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        LoyaltyException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(code));
    }
}
