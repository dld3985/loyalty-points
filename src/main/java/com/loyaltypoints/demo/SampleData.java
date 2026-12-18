package com.loyaltypoints.demo;

import com.loyaltypoints.config.AppProfiles;
import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.service.PurchaseService;
import com.loyaltypoints.service.RedemptionService;
import com.loyaltypoints.service.RefundService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Records five sample customers, so a demonstration has something to look at. A one-shot job
 * (profile {@code seed}): it runs, records, and the process ends.
 *
 * <p>Nothing is written to the database directly. Every customer is made by the service's own
 * operations, in the order a real customer would have used them, with the job's clock set
 * back to when each thing is supposed to have happened. So the sample customers obey every
 * rule real ones do, and points earned over a year ago have really expired.
 *
 * <p>Safe to run again: every purchase, redemption and refund carries its own id, and the
 * service changes nothing when it sees one it already has.
 */
@Component
@Profile(AppProfiles.SEED)
public class SampleData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleData.class);

    private final PurchaseService purchases;
    private final RedemptionService redemptions;
    private final RefundService refunds;
    private final LoyaltyProperties properties;
    private final SampleClock clock;

    public SampleData(
            PurchaseService purchases,
            RedemptionService redemptions,
            RefundService refunds,
            LoyaltyProperties properties,
            SampleClock clock) {
        this.purchases = purchases;
        this.redemptions = redemptions;
        this.refunds = refunds;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.demo().sampleData()) {
            log.info("Sample data is off (loyalty.demo.sample-data=false): nothing was recorded.");
            return;
        }
        log.warn("Sample data is ON (loyalty.demo.sample-data=true): "
                + "sample customers are being recorded. Demonstration only.");
        Instant today = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        List<Consumer<Customer>> stories = List.of(
                SampleData::justJoined,
                SampleData::regular,
                SampleData::bigSpender,
                SampleData::refundedAndOwing,
                SampleData::pointsExpired);
        List<String> ids = List.of("sample-ava", "sample-ben", "sample-cara", "sample-dev", "sample-eli");
        int recorded = 0;
        for (int i = 0; i < stories.size(); i++) {
            try {
                stories.get(i).accept(new Customer(ids.get(i), today));
                recorded++;
            } catch (LoyaltyException refused) {
                // A deployment configured so that a story cannot happen still starts; it has one customer fewer.
                // TODO(FW-04): each step of a story is its own transaction, so a story refused part-way
                // leaves the steps before it recorded. One transaction per story would leave nothing.
                log.atWarn()
                        .addKeyValue(LogFields.ERROR_CODE, refused.code())
                        .log("Sample customer {} could not be recorded under this configuration", ids.get(i));
            }
        }
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.SAMPLE_DATA_RECORDED)
                .addKeyValue(LogFields.SAMPLE_CUSTOMERS, recorded)
                .log("Sample data recorded");
    }

    /** A few small purchases and a first coffee: 10 points, no tier. */
    private static void justJoined(Customer ava) {
        ava.daysAgo(6).buys("sample-order-101", "42.50");
        ava.daysAgo(2).buys("sample-order-102", "18.99");
        ava.daysAgo(1).redeems("sample-redeem-101", "free-coffee");
    }

    /** Shops every month or two and spends what is earned: Silver, with two redemptions to look at. */
    private static void regular(Customer ben) {
        ben.daysAgo(200).buys("sample-order-201", "120.00");
        ben.daysAgo(150).buys("sample-order-202", "89.90");
        ben.daysAgo(120).redeems("sample-redeem-201", "free-lunch");
        ben.daysAgo(75).buys("sample-order-203", "240.00");
        ben.daysAgo(30).buys("sample-order-204", "310.25");
        ben.daysAgo(10).redeems("sample-redeem-202", "tote-bag");
    }

    /** Three large purchases inside a year: PLATINUM, nothing left to qualify for. */
    private static void bigSpender(Customer cara) {
        cara.daysAgo(300).buys("sample-order-301", "2400.00");
        cara.daysAgo(180).buys("sample-order-302", "1850.00");
        cara.daysAgo(60).buys("sample-order-303", "990.00");
        cara.daysAgo(45).redeems("sample-redeem-301", "tote-bag");
        cara.daysAgo(20).redeems("sample-redeem-302", "free-lunch");
    }

    /** Spent points, then returned the purchase that earned them: owes points, and has begun to repay. */
    private static void refundedAndOwing(Customer dev) {
        dev.daysAgo(40).buys("sample-order-401", "620.00");
        dev.daysAgo(35).redeems("sample-redeem-401", "tote-bag");
        dev.daysAgo(20).isRefunded("sample-order-401", "sample-refund-401", "620.00");
        dev.daysAgo(5).buys("sample-order-402", "80.00");
    }

    /** A large purchase over a year ago whose points mostly expired unused, and a part refund since. */
    private static void pointsExpired(Customer eli) {
        eli.daysAgo(420).buys("sample-order-501", "5200.00");
        eli.daysAgo(400).redeems("sample-redeem-501", "free-lunch");
        eli.daysAgo(90).buys("sample-order-502", "300.00");
        eli.daysAgo(50).redeems("sample-redeem-502", "free-coffee");
        eli.daysAgo(15).isRefunded("sample-order-502", "sample-refund-501", "100.00");
    }

    /** One sample customer, and the moment the next thing they do is supposed to have happened. */
    private final class Customer {

        private final String id;
        private final Instant today;

        private Customer(String id, Instant today) {
            this.id = id;
            this.today = today;
        }

        Customer daysAgo(int days) {
            clock.set(today.minus(Duration.ofDays(days)));
            return this;
        }

        void buys(String purchaseId, String amount) {
            purchases.record(id, purchaseId, money(amount), properties.currency(), null);
        }

        void redeems(String idempotencyKey, String rewardCode) {
            redemptions.redeem(id, idempotencyKey, rewardCode);
        }

        void isRefunded(String purchaseId, String refundId, String amount) {
            refunds.refund(id, purchaseId, refundId, money(amount), properties.currency());
        }

        /** The amount in as many decimal places as the deployment's currency has. */
        private BigDecimal money(String amount) {
            int places = Currency.getInstance(properties.currency()).getDefaultFractionDigits();
            return new BigDecimal(amount).setScale(Math.max(places, 0), RoundingMode.DOWN);
        }
    }
}
