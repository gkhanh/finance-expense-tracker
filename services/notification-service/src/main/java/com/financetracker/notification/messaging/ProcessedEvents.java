package com.financetracker.notification.messaging;

import com.financetracker.notification.web.Db;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes Kafka consumers idempotent. Kafka delivers at least once (a consumer can crash after its
 * database commit but before committing the offset, and the outbox relay can publish twice), so
 * every handler first records the event id <b>in the same transaction as its effect</b>:
 * <ul>
 *   <li>first delivery: the insert succeeds and the effect runs;</li>
 *   <li>any later delivery: the insert finds the id and the handler skips the event;</li>
 *   <li>two deliveries at once: the second insert waits for the first transaction and then
 *       finds the id.</li>
 * </ul>
 */
@Component
public class ProcessedEvents {

    private final JdbcClient jdbc;
    private final Clock clock;

    public ProcessedEvents(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return true if this is the first time the event is seen, so the caller should apply it */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId, String topic, String eventType) {
        return jdbc.sql("""
                        INSERT INTO processed_events (event_id, topic, event_type, processed_at)
                        VALUES (:id, :topic, :type, :now)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("id", eventId)
                .param("topic", topic)
                .param("type", eventType)
                .param("now", Db.ts(clock.instant()))
                .update() == 1;
    }
}
