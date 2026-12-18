package com.loyaltypoints.config;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The only place the application reads the time, so tests can control it. */
@Component
public class TimeSource {

    private final Clock clock;

    /** Uses a {@link Clock} bean if one is supplied (tests do); otherwise the system clock in UTC. */
    public TimeSource(ObjectProvider<Clock> clock) {
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    /** Microsecond precision, matching what PostgreSQL stores, so values survive a round trip unchanged. */
    public Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
