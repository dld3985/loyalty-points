package com.loyaltypoints.demo;

import com.loyaltypoints.config.AppProfiles;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The clock of the sample-data job, which can be set back. It exists only in that job's own
 * process (profile {@code seed}); the service that answers requests always reads real time.
 * In that job it is the clock, whatever other clock may have been supplied.
 */
@Component
@Primary
@Profile(AppProfiles.SEED)
public class SampleClock extends Clock {

    private volatile Instant set;

    void set(Instant instant) {
        this.set = instant;
    }

    @Override
    public Instant instant() {
        Instant current = set;
        return current != null ? current : Instant.now();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
