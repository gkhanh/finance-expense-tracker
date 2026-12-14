package com.financetracker.core.shared.idempotency;

import com.financetracker.core.shared.web.Db;
import java.time.Clock;
import java.time.Duration;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keys are kept 7 days: far longer than any client retries a request, short enough that the
 * table stays small. Runs on one instance at a time (ShedLock).
 */
@Component
class IdempotencyKeyCleanup {

    static final Duration RETENTION = Duration.ofDays(7);
    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanup.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    IdempotencyKeyCleanup(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "0 30 3 * * *")
    @SchedulerLock(name = "core-idempotency-cleanup", lockAtMostFor = "PT10M")
    void deleteExpiredKeys() {
        int deleted = jdbc.sql("DELETE FROM idempotency_keys WHERE created_at < :cutoff")
                .param("cutoff", Db.ts(clock.instant().minus(RETENTION)))
                .update();
        log.info("Deleted {} expired idempotency keys", deleted);
    }
}
