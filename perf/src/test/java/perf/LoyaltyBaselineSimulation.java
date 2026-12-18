package perf;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.during;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.feed;
import static io.gatling.javaapi.core.CoreDsl.pause;
import static io.gatling.javaapi.core.CoreDsl.percent;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/**
 * Baseline load: a fixed number of concurrent callers, each looping over a 60/30/10 mix of
 * balance reads, purchases and redemptions against customers seeded by perf/sql/seed.sql.
 *
 * <p>This measures; it does not judge. There is deliberately no latency assertion: a target
 * is only meaningful once a baseline exists and someone has decided what "fast enough" is.
 * A refused redemption (409 INSUFFICIENT_POINTS) is a correct answer, not an error.
 *
 * <p>Settings (system properties): perf.baseUrl, perf.users, perf.durationSeconds,
 * perf.customers, perf.pauseMillis, perf.seed.
 */
public class LoyaltyBaselineSimulation extends Simulation {

    private static final String BASE_URL = System.getProperty("perf.baseUrl", "http://127.0.0.1:18080");
    private static final int USERS = Integer.getInteger("perf.users", 16);
    private static final int DURATION_SECONDS = Integer.getInteger("perf.durationSeconds", 60);
    private static final int CUSTOMERS = Integer.getInteger("perf.customers", 5000);
    private static final int PAUSE_MILLIS = Integer.getInteger("perf.pauseMillis", 0);
    private static final long SEED = Long.getLong("perf.seed", 20261217L);

    private final Random random = new Random(SEED);

    private final Iterator<Map<String, Object>> feeder = Stream.generate(() -> {
        synchronized (random) {
            return Map.<String, Object>of(
                    "customer", String.format("perf-%06d", 1 + random.nextInt(CUSTOMERS)),
                    "purchaseId", "perf-run-" + UUID.randomUUID(),
                    "idempotencyKey", "perf-" + UUID.randomUUID(),
                    "amount", String.format(java.util.Locale.ROOT, "%.2f", 1 + random.nextDouble() * 149));
        }
    }).iterator();

    private final HttpProtocolBuilder protocol = http
            .baseUrl(BASE_URL)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json");

    private final ChainBuilder balance = exec(http("balance")
            .get("/api/v1/customers/#{customer}/balance")
            .check(status().is(200)));

    private final ChainBuilder earn = exec(http("earn")
            .post("/api/v1/customers/#{customer}/purchases")
            .body(StringBody("{\"purchaseId\":\"#{purchaseId}\",\"amount\":#{amount},\"currency\":\"USD\"}"))
            .check(status().is(201)));

    private final ChainBuilder redeem = exec(http("redeem")
            .post("/api/v1/customers/#{customer}/redemptions")
            .header("Idempotency-Key", "#{idempotencyKey}")
            .body(StringBody("{\"rewardCode\":\"free-coffee\"}"))
            .check(status().in(201, 409)));

    private final ScenarioBuilder mix = scenario("loyalty mix 60/30/10")
            .exec(during(Duration.ofSeconds(DURATION_SECONDS)).on(
                    feed(feeder)
                            .exec(randomSwitch().on(
                                    percent(60.0).then(balance),
                                    percent(30.0).then(earn),
                                    percent(10.0).then(redeem)))
                            .exec(pause(Duration.ofMillis(PAUSE_MILLIS)))));

    {
        setUp(mix.injectOpen(atOnceUsers(USERS))).protocols(protocol);
    }
}
