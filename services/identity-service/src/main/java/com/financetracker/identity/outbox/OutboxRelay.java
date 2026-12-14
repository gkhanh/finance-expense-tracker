package com.financetracker.identity.outbox;

import java.time.Clock;
import java.time.Duration;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls the outbox and hands batches to {@link OutboxPublisher}.
 *
 * <p>ShedLock makes sure only one instance relays at a time. With two relays, rows of the same
 * user could be sent by different instances in parallel and arrive out of order; with one relay
 * they leave in commit order, and Kafka keeps the order per key (userId).
 *
 * <p>Trade-off: polling adds up to ~0.5 s latency. Change-data-capture (Debezium reading the
 * Postgres WAL) avoids polling but is another system to run; noted in ADR-004.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 100;

    private final OutboxPublisher publisher;
    private final Clock clock;

    public OutboxRelay(OutboxPublisher publisher, Clock clock) {
        this.publisher = publisher;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${identity.outbox.poll-interval-ms:500}")
    @SchedulerLock(name = "identity-outbox-relay", lockAtMostFor = "PT1M")
    public void relay() {
        try {
            int published;
            do {
                published = publisher.publishBatch(BATCH_SIZE);
            } while (published == BATCH_SIZE);
        } catch (RuntimeException e) {
            // Nothing is lost: the rows stay unpublished and the next run retries them.
            log.warn("Outbox relay failed, will retry: {}", e.toString());
        }
    }

    @Scheduled(cron = "0 15 3 * * *")
    @SchedulerLock(name = "identity-outbox-cleanup", lockAtMostFor = "PT10M")
    public void cleanup() {
        int deleted = publisher.deletePublishedBefore(clock.instant().minus(Duration.ofDays(7)));
        log.info("Deleted {} published outbox rows", deleted);
    }
}
