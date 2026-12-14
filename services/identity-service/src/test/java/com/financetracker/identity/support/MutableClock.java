package com.financetracker.identity.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * A clock that tests move by hand, to reach expiry times (challenges, tokens) without sleeping.
 * Every production class reads time from the injected {@link Clock}, which is what makes this work.
 */
public class MutableClock extends Clock {

    private volatile Instant now;

    public MutableClock() {
        reset();
    }

    /** Back to the real current time (whole seconds, so TOTP steps are easy to reason about). */
    public final void reset() {
        now = Instant.ofEpochSecond(Instant.now().getEpochSecond());
    }

    public void advance(Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException();
    }
}
