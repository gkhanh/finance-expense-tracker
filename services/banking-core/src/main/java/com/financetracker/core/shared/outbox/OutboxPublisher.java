package com.financetracker.core.shared.outbox;

import com.financetracker.core.shared.web.Db;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes one batch of outbox rows to Kafka and marks them published, in one transaction.
 *
 * <p>Delivery is <b>at least once</b>: if the process dies after Kafka accepted the messages but
 * before the commit, the rows are sent again on the next run. That is why every message carries
 * its {@code eventId} and every consumer deduplicates on it. The reverse (marked published but
 * never sent) cannot happen, because rows are only marked after Kafka acknowledged them.
 */
@Component
public class OutboxPublisher {

    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(10);

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;

    public OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka, Clock clock) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.clock = clock;
    }

    private record Row(UUID id, String topic, String key, String eventType, String payload,
                       String correlationId) {}

    /** @return number of rows published (0 when the outbox is empty) */
    @Transactional
    public int publishBatch(int batchSize) {
        // SKIP LOCKED: rows locked by another publisher are skipped instead of waited for.
        List<Row> rows = jdbc.sql("""
                SELECT id, topic, message_key, event_type, payload, correlation_id FROM outbox
                WHERE published_at IS NULL
                ORDER BY created_at, id
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """)
                .param("limit", batchSize)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getString("topic"),
                        rs.getString("message_key"), rs.getString("event_type"), rs.getString("payload"),
                        rs.getString("correlation_id")))
                .list();
        if (rows.isEmpty()) {
            return 0;
        }

        List<CompletableFuture<?>> sends = new ArrayList<>();
        for (Row row : rows) {
            ProducerRecord<String, String> record = new ProducerRecord<>(row.topic(), row.key(), row.payload());
            record.headers().add("eventId", row.id().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add("eventType", row.eventType().getBytes(StandardCharsets.UTF_8));
            if (row.correlationId() != null) {
                record.headers().add("correlationId", row.correlationId().getBytes(StandardCharsets.UTF_8));
            }
            sends.add(kafka.send(record));
        }
        // Wait for every acknowledgement; any failure throws and rolls back, so rows are retried.
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new))
                    .get(SEND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Kafka did not acknowledge the outbox batch", e);
        }

        jdbc.sql("UPDATE outbox SET published_at = :now WHERE id IN (:ids)")
                .param("now", Db.ts(clock.instant()))
                .param("ids", rows.stream().map(Row::id).toList())
                .update();
        return rows.size();
    }

    /** Published rows are only kept a week, for debugging; the outbox is not an event store. */
    @Transactional
    public int deletePublishedBefore(java.time.Instant cutoff) {
        return jdbc.sql("DELETE FROM outbox WHERE published_at IS NOT NULL AND published_at < :cutoff")
                .param("cutoff", Db.ts(cutoff))
                .update();
    }
}
