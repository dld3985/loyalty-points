package com.loyaltypoints.config;

import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.MonthEndRule;
import com.loyaltypoints.domain.PolicyChangeMode;
import com.loyaltypoints.domain.TierRules;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The program this deployment runs, and how the service is to behave. Every value is
 * validated when the application starts, so a misconfigured deployment refuses to start
 * instead of misbehaving later.
 *
 * <p>Nothing about any one company is in the code: a program's name, currency, earn rate,
 * expiry, tiers and rewards are all here, and a deployment sets them in its program file.
 */
@ConfigurationProperties("loyalty")
public record LoyaltyProperties(
        Program program,
        String currency,
        Earn earn,
        Expiry expiry,
        Tiers tiers,
        List<RewardDefinition> rewards,
        Limits limits,
        Features features,
        Demo demo) {

    private static final int MAX_PROGRAM_NAME_LENGTH = 80;
    private static final int MAX_REWARD_NAME_LENGTH = 120;
    private static final int MAX_TIER_WINDOW_MONTHS = 120;
    private static final int MIN_REQUEST_BYTES = 256;
    private static final int MAX_REQUEST_BYTES = 1_048_576;
    private static final Duration MAX_FUTURE_PURCHASE_TOLERANCE = Duration.ofHours(24);
    private static final int MAX_RETRY_AFTER_SECONDS = 3600;

    public LoyaltyProperties {
        require(program != null, "loyalty.program is required");
        require(currency != null && !currency.isBlank(), "loyalty.currency is required");
        require(earn != null, "loyalty.earn is required");
        require(expiry != null, "loyalty.expiry is required");
        require(limits != null, "loyalty.limits is required");
        require(features != null, "loyalty.features is required");
        require(tiers != null, "loyalty.tiers is required");
        require(demo != null, "loyalty.demo is required");
        rewards = rewards == null ? List.of() : List.copyOf(rewards);
        Set<String> codes = new HashSet<>();
        for (RewardDefinition reward : rewards) {
            require(codes.add(reward.code()), "loyalty.rewards: the code " + reward.code() + " is used twice");
        }
    }

    /** What the program is called, for whoever shows it to a customer. */
    public record Program(String name) {
        public Program {
            require(
                    name != null && !name.isBlank() && name.length() <= MAX_PROGRAM_NAME_LENGTH,
                    "loyalty.program.name is required and at most " + MAX_PROGRAM_NAME_LENGTH + " characters");
        }
    }

    /**
     * How far back purchases count towards a tier, and the program's levels, lowest first.
     * The levels themselves are validated where they are used, by {@link TierRules}.
     */
    public record Tiers(int windowMonths, List<TierRules.Level> levels) {
        public Tiers {
            require(
                    windowMonths > 0 && windowMonths <= MAX_TIER_WINDOW_MONTHS,
                    "loyalty.tiers.window-months must be between 1 and " + MAX_TIER_WINDOW_MONTHS);
            levels = levels == null ? List.of() : List.copyOf(levels);
        }
    }

    /** One reward of the program's catalog. {@code active} left out means the reward can be redeemed. */
    public record RewardDefinition(String code, String name, long costPoints, Boolean active) {
        public RewardDefinition {
            try {
                Identifiers.rewardCode(code);
            } catch (LoyaltyException e) {
                throw new IllegalArgumentException(
                        "loyalty.rewards: a code must be 1-64 lower-case letters, digits or '-', got: " + code);
            }
            require(
                    name != null && !name.isBlank() && name.length() <= MAX_REWARD_NAME_LENGTH,
                    "loyalty.rewards: " + code + " needs a name of at most " + MAX_REWARD_NAME_LENGTH + " characters");
            require(costPoints > 0, "loyalty.rewards: cost-points of " + code + " must be positive");
        }

        public boolean redeemable() {
            return active == null || active;
        }
    }

    public record Earn(long pointsPerUnit) {
        public Earn {
            require(pointsPerUnit > 0, "loyalty.earn.points-per-unit must be positive");
        }
    }

    public record Expiry(
            String defaultPolicy, String zone, MonthEndRule monthEndRule, PolicyChangeMode policyChangeMode) {
        public Expiry {
            require(defaultPolicy != null && !defaultPolicy.isBlank(), "loyalty.expiry.default-policy is required");
            require(monthEndRule != null, "loyalty.expiry.month-end-rule is required");
            require(policyChangeMode != null, "loyalty.expiry.policy-change-mode is required");
            try {
                ZoneId.of(zone);
            } catch (DateTimeException | NullPointerException e) {
                throw new IllegalArgumentException("loyalty.expiry.zone is not a valid time zone: " + zone);
            }
        }

        public ZoneId zoneId() {
            return ZoneId.of(zone);
        }
    }

    /**
     * Bounds on what the service accepts, and what it tells a caller it could not answer.
     *
     * @param maxPurchaseAmount       the largest purchase accepted, in the program's currency
     * @param maxRequestBytes         the largest request body accepted
     * @param futurePurchaseTolerance how far ahead of this service's clock a purchase may be dated
     *                                before it is refused as being in the future: room for the
     *                                difference between two machines' clocks
     * @param retryAfterSeconds       what the Retry-After header says when the database is busy
     *                                or cannot be reached
     */
    public record Limits(
            BigDecimal maxPurchaseAmount,
            int maxRequestBytes,
            Duration futurePurchaseTolerance,
            int retryAfterSeconds) {
        public Limits {
            require(
                    maxPurchaseAmount != null && maxPurchaseAmount.signum() > 0,
                    "loyalty.limits.max-purchase-amount must be positive");
            require(
                    maxRequestBytes >= MIN_REQUEST_BYTES && maxRequestBytes <= MAX_REQUEST_BYTES,
                    "loyalty.limits.max-request-bytes must be between " + MIN_REQUEST_BYTES + " and "
                            + MAX_REQUEST_BYTES);
            require(
                    futurePurchaseTolerance != null
                            && !futurePurchaseTolerance.isNegative()
                            && futurePurchaseTolerance.compareTo(MAX_FUTURE_PURCHASE_TOLERANCE) <= 0,
                    "loyalty.limits.future-purchase-tolerance must be between 0 and "
                            + MAX_FUTURE_PURCHASE_TOLERANCE.toHours() + " hours");
            require(
                    retryAfterSeconds >= 1 && retryAfterSeconds <= MAX_RETRY_AFTER_SECONDS,
                    "loyalty.limits.retry-after-seconds must be between 1 and " + MAX_RETRY_AFTER_SECONDS);
        }
    }

    /**
     * Features that are planned and not built. Each has its flag here, off, and a
     * {@code TODO(<flag>)} in the code where it would attach, so what is missing can be listed
     * by searching for {@code TODO(}. The same search finds the smaller improvements left for
     * later, marked {@code TODO(FW-nn)} and listed in docs/release-readiness.md. A flag cannot
     * be switched on with nothing behind it: the application refuses to start.
     *
     * @param authentication  the service checks who is calling. On, it needs an
     *                        {@code AccessPolicy} bean to be supplied; none is shipped
     * @param rateLimiting    the service limits how often a caller may call
     * @param programAdminApi the program can be changed through the API instead of its file
     */
    public record Features(boolean authentication, boolean rateLimiting, boolean programAdminApi) {
        public Features {
            // TODO(rate-limiting): a limit per caller in front of /api, answered 429 with
            // Retry-After. It needs to know the caller, so authentication comes first.
            require(!rateLimiting, "loyalty.features.rate-limiting is not built and cannot be switched on");
            // TODO(program-admin-api): see ProgramController.
            require(!programAdminApi, "loyalty.features.program-admin-api is not built and cannot be switched on");
        }
    }

    /**
     * Aids for demonstrating the service. Each one is off as shipped, because each gives a
     * caller something no customer-facing deployment should.
     *
     * @param customerList serve the list of every customer id
     * @param sampleData   let the sample-data job (profile {@code seed}) record its sample customers
     */
    public record Demo(boolean customerList, boolean sampleData) {}

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
