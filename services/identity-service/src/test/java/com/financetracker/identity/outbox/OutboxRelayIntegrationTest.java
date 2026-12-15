package com.financetracker.identity.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.web.Db;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;

class OutboxRelayIntegrationTest extends IntegrationTestBase {

    @Autowired
    private KafkaContainer kafka;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private LockProvider lockProvider;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void registeredUserIsPublishedToKafkaWithItsEventId() {
        TestUser user = registerUser();
        UUID eventId = outboxIdFor(user.id());

        await().atMost(Duration.ofSeconds(15)).until(() -> publishedAt(eventId).isPresent());

        ConsumerRecord<String, String> record = findRecord(user.id().toString(), Duration.ofSeconds(15));
        assertThat(header(record, "eventId")).isEqualTo(eventId.toString());
        assertThat(header(record, "eventType")).isEqualTo("UserRegistered");
        assertThat(record.value()).contains(user.username());
    }

    @Test
    void theIdOfTheRequestTravelsWithTheEvent() {
        String requestId = UUID.randomUUID().toString();
        String name = unique("trace");
        String userId = api.post("/api/auth/register").header("X-Request-Id", requestId)
                .json(Map.of("username", name, "email", name + "@example.com", "password", PASSWORD))
                .send().field("id");

        ConsumerRecord<String, String> record = findRecord(userId, Duration.ofSeconds(15));

        assertThat(header(record, "correlationId")).isEqualTo(requestId);
    }

    @Test
    void theAgeOfTheOldestWaitingEventIsAMetric() {
        SimpleLock relayLock = pauseScheduledRelay();
        try {
            insertOutboxRow("metric");
            clock.advance(Duration.ofMinutes(5));

            String metrics = api.get("/actuator/prometheus").send().text();

            double age = metrics.lines().filter(line -> line.startsWith("outbox_oldest_age_seconds{")).findFirst()
                    .map(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1))).orElseThrow();
            assertThat(age).isGreaterThanOrEqualTo(300);
        } finally {
            relayLock.unlock();
        }
    }

    @Test
    void rowsStayUnpublishedWhenKafkaFailsAndAreSentLater() {
        SimpleLock relayLock = pauseScheduledRelay();
        try {
            UUID eventId = insertOutboxRow(UUID.randomUUID().toString());

            @SuppressWarnings("unchecked")
            KafkaTemplate<String, String> brokenKafka = mock(KafkaTemplate.class);
            when(brokenKafka.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                    .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker unavailable")));
            OutboxPublisher failing = new OutboxPublisher(jdbc, brokenKafka, clock);

            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> failing.publishBatch(100)))
                    .isInstanceOf(IllegalStateException.class);
            // Nothing is marked published without a broker acknowledgement.
            assertThat(publishedAt(eventId)).isEmpty();

            // Kafka is back: the next run sends it.
            assertThat(publisher.publishBatch(100)).isGreaterThanOrEqualTo(1);
            assertThat(publishedAt(eventId)).isPresent();
        } finally {
            relayLock.unlock();
        }
    }

    @Test
    void cleanupDeletesOnlyOldPublishedRows() {
        SimpleLock relayLock = pauseScheduledRelay();
        try {
            UUID old = insertOutboxRow("cleanup-old");
            UUID recent = insertOutboxRow("cleanup-recent");
            markPublished(old, clock.instant().minus(Duration.ofDays(8)));
            markPublished(recent, clock.instant().minus(Duration.ofDays(1)));

            publisher.deletePublishedBefore(clock.instant().minus(Duration.ofDays(7)));

            assertThat(rowExists(old)).isFalse();
            assertThat(rowExists(recent)).isTrue();
        } finally {
            relayLock.unlock();
        }
    }

    /**
     * Takes the relay's ShedLock lock, exactly as a second instance of the service would. While we
     * hold it, the scheduled relay in this JVM skips its runs, so the test controls publishing.
     */
    private SimpleLock pauseScheduledRelay() {
        LockConfiguration config = new LockConfiguration(Instant.now(), "identity-outbox-relay",
                Duration.ofMinutes(2), Duration.ZERO);
        List<SimpleLock> holder = new ArrayList<>();
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            lockProvider.lock(config).ifPresent(holder::add);
            return !holder.isEmpty();
        });
        return holder.getFirst();
    }

    private UUID insertOutboxRow(String key) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO outbox (id, topic, message_key, event_type, payload, created_at)
                VALUES (:id, 'identity.events', :key, 'TestEvent', '{}', :now)
                """)
                .param("id", id)
                .param("key", key)
                .param("now", Db.ts(clock.instant()))
                .update();
        return id;
    }

    private void markPublished(UUID id, Instant at) {
        jdbc.sql("UPDATE outbox SET published_at = :at WHERE id = :id")
                .param("at", Db.ts(at)).param("id", id).update();
    }

    private boolean rowExists(UUID id) {
        return jdbc.sql("SELECT count(*) FROM outbox WHERE id = :id").param("id", id).query(Long.class).single() == 1;
    }

    private UUID outboxIdFor(UUID userId) {
        return jdbc.sql("SELECT id FROM outbox WHERE message_key = :key")
                .param("key", userId.toString()).query(UUID.class).single();
    }

    private Optional<Instant> publishedAt(UUID id) {
        return jdbc.sql("SELECT published_at FROM outbox WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> Optional.ofNullable(rs.getObject("published_at", java.time.OffsetDateTime.class))
                        .map(java.time.OffsetDateTime::toInstant))
                .single();
    }

    private ConsumerRecord<String, String> findRecord(String key, Duration timeout) {
        Properties props = new Properties();
        props.putAll(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()));
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(IdentityEvents.TOPIC));
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("No Kafka record with key " + key);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }
}
