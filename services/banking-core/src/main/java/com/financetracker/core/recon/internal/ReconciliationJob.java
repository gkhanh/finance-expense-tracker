package com.financetracker.core.recon.internal;

import java.time.LocalDate;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every night: yesterday, and the day before once more, so money that was booked hours late
 * closes its own issue. Integration tests turn this bean off and call it themselves.
 */
@Component
@ConditionalOnBooleanProperty("banking.recon.job-enabled")
class ReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final ReconciliationService service;

    ReconciliationJob(ReconciliationService service) {
        this.service = service;
    }

    @Scheduled(cron = "${banking.recon.cron}", zone = "${banking.limits.zone}")
    @SchedulerLock(name = "core-reconciliation", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    void reconcile() {
        LocalDate today = service.today();
        for (LocalDate day : List.of(today.minusDays(2), today.minusDays(1))) {
            try {
                service.run(day);
            } catch (RuntimeException e) {
                log.error("Reconciliation of {} failed; run it again from the back office", day, e);
            }
        }
    }
}
