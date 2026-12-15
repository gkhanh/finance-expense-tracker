package com.financetracker.core.shared.outbox;

import com.financetracker.core.shared.web.CorrelationIdFilter;
import com.financetracker.core.shared.web.Db;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event to the outbox table <b>in the caller's transaction</b>.
 *
 * <p>This is the core of the transactional outbox pattern: the business change (e.g. the new user
 * row) and "this event must be published" commit or roll back together. Publishing directly to
 * Kafka inside the transaction would break if Kafka succeeded and the DB commit then failed (an
 * event about a user that does not exist), or the reverse (a user nobody hears about).
 *
 * <p>{@link Propagation#MANDATORY} makes calling this without a transaction a bug that fails
 * immediately, instead of silently publishing an event for a change that might roll back.
 */
@Component
public class OutboxWriter {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public OutboxWriter(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /**
     * @param topic   Kafka topic
     * @param key     Kafka message key; events with the same key keep their order (we use userId)
     * @param payload event body, serialised to JSON inside a standard envelope
     * @return the event id, which consumers use to deduplicate
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID write(String topic, String key, String eventType, Object payload) {
        UUID eventId = UUID.randomUUID();
        Instant occurredAt = clock.instant();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("occurredAt", occurredAt.toString());
        envelope.put("payload", payload);

        jdbc.sql("""
                INSERT INTO outbox (id, topic, message_key, event_type, payload, correlation_id, created_at)
                VALUES (:id, :topic, :key, :eventType, :payload, :correlationId, :createdAt)
                """)
                .param("id", eventId)
                .param("topic", topic)
                .param("key", key)
                .param("eventType", eventType)
                .param("payload", json.writeValueAsString(envelope))
                .param("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY))
                .param("createdAt", Db.ts(occurredAt))
                .update();
        return eventId;
    }
}
