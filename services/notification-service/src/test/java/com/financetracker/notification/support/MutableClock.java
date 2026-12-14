package com.financetracker.notification.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * A clock that tests move by hand, to reach daily limits and token expiry without sleeping.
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

    /** Jumps to a fixed time, e.g. just before midnight in Vietnam for daily-limit tests. */
    public void set(Instant instant) {
        now = instant;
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
