package com.financetracker.notification.email;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Emails that wait or were given up, read from the database at every scrape. */
@Component
class EmailMetrics implements MeterBinder {

    private final JdbcClient jdbc;
    private final Clock clock;

    EmailMetrics(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("emails.oldest.pending.age", this, EmailMetrics::oldestPendingAge)
                .baseUnit("seconds")
                .description("Age of the oldest email not sent yet")
                .register(registry);
        Gauge.builder("emails.failed", this, EmailMetrics::failed)
                .description("Emails given up after the attempt limit")
                .register(registry);
    }

    private double oldestPendingAge() {
        return jdbc.sql("SELECT created_at FROM emails WHERE status = 'PENDING' ORDER BY created_at LIMIT 1")
                .query(OffsetDateTime.class)
                .optional()
                .map(oldest -> Duration.between(oldest.toInstant(), clock.instant()).toMillis() / 1000.0)
                .orElse(0.0);
    }

    private double failed() {
        return jdbc.sql("SELECT COUNT(*) FROM emails WHERE status = 'FAILED'").query(Long.class).single();
    }
}
