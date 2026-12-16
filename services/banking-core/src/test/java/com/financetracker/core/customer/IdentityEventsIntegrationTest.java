package com.financetracker.core.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.financetracker.core.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * banking-core consuming identity-service's events from a real Kafka: the wallet appears once,
 * whatever Kafka delivers twice, and bad messages end up in the dead-letter topic.
 */
class IdentityEventsIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "identity.events";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    KafkaTemplate<String, String> kafka;

    // Boot's factory: it knows the Testcontainers broker (from @ServiceConnection, not a property).
    @Autowired
    ConsumerFactory<String, String> consumers;

    @Test
    void userRegisteredOpensAWallet() {
        UUID userId = UUID.randomUUID();
        String username = unique("kafka");
        publish(UUID.randomUUID(), "UserRegistered", userId, userRegistered(userId, username));

        await().atMost(WAIT).until(() -> walletCount(userId) == 1);
        assertThat(jdbc.sql("SELECT username FROM customers WHERE user_id = :id").param("id", userId)
                .query(String.class).single()).isEqualTo(username);
    }

    @Test
    void theSameEventDeliveredTwiceIsAppliedOnce() {
        UUID userId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String payload = userRegistered(userId, unique("dup"));
        publish(eventId, "UserRegistered", userId, payload);
        publish(eventId, "UserRegistered", userId, payload);
        // A later marker event on the same key (same partition) proves both were consumed.
        UUID marker = UUID.randomUUID();
        publish(marker, "SomethingNew", userId, "{\"eventId\":\"" + marker + "\",\"eventType\":\"SomethingNew\",\"payload\":{}}");

        await().atMost(WAIT).until(() -> processed(marker));
        assertThat(walletCount(userId)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM processed_events WHERE event_id = :id").param("id", eventId)
                .query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void aSecondEventForTheSameUserKeepsOneWallet() {
        UUID userId = UUID.randomUUID();
        String payload = userRegistered(userId, unique("again"));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        publish(first, "UserRegistered", userId, payload);
        publish(second, "UserRegistered", userId, payload);

        await().atMost(WAIT).until(() -> processed(first) && processed(second));
        assertThat(walletCount(userId)).isEqualTo(1);
    }

    @Test
    void userClosedErasesTheNameAndTheirNotesAndKeepsTheWallet() {
        TestCustomer alice = newCustomer();
        TestCustomer bob = newCustomer();
        for (TestCustomer customer : List.of(alice, bob)) {
            api.post("/api/expenses").bearer(customer.token()).header("Idempotency-Key", newKey()).json(Map.of(
                    "amount", 1, "category", "Food", "description", "x", "date", "2026-12-01")).send();
            api.post("/api/revenues").bearer(customer.token()).header("Idempotency-Key", newKey()).json(Map.of(
                    "amount", 1, "source", "Salary", "date", "2026-12-01")).send();
        }
        assertThat(records(alice)).isEqualTo(2);
        String replacement = "closed_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        publish(UUID.randomUUID(), "UserClosed", alice.id(), """
                {"eventId":"%s","eventType":"UserClosed","payload":{"userId":"%s","username":"%s"}}
                """.formatted(UUID.randomUUID(), alice.id(), replacement));

        await().atMost(WAIT).until(() -> jdbc.sql("SELECT username FROM customers WHERE user_id = :id")
                .param("id", alice.id()).query(String.class).single().equals(replacement));
        assertThat(walletCount(alice.id())).isEqualTo(1);
        assertThat(records(alice)).isZero();
        assertThat(records(bob)).isEqualTo(2);
    }

    private long records(TestCustomer customer) {
        return jdbc.sql("SELECT (SELECT COUNT(*) FROM expenses WHERE user_id = :id) "
                        + "+ (SELECT COUNT(*) FROM revenues WHERE user_id = :id)")
                .param("id", customer.id()).query(Long.class).single();
    }

    @Test
    void unknownEventTypesAreRecordedAndIgnored() {
        UUID eventId = UUID.randomUUID();
        publish(eventId, "UserRenamed", UUID.randomUUID(),
                "{\"eventId\":\"" + eventId + "\",\"eventType\":\"UserRenamed\",\"payload\":{\"x\":1}}");
        await().atMost(WAIT).until(() -> processed(eventId));
    }

    @Test
    void malformedMessageGoesToTheDeadLetterTopic() {
        String key = "malformed-" + UUID.randomUUID();
        kafka.send(new ProducerRecord<>(TOPIC, key, "this is not json")).join();

        assertThat(readDeadLetter(key)).isEqualTo("this is not json");
    }

    @Test
    void messageThatKeepsFailingIsRetriedThenDeadLettered() {
        // Valid event, but its username belongs to another customer: the insert violates the
        // unique index every time, so retries cannot help and it must not block the partition.
        String taken = unique("taken");
        onboarding.onboard(UUID.randomUUID(), taken, Instant.now());
        UUID userId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        publish(eventId, "UserRegistered", userId, userRegistered(userId, taken.toUpperCase()));

        assertThat(readDeadLetter(userId.toString())).contains(userId.toString());
        assertThat(walletCount(userId)).isZero();
        assertThat(processed(eventId)).isFalse();
    }

    private void publish(UUID eventId, String type, UUID key, String value) {
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, key.toString(), value);
        record.headers().add("eventId", eventId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventType", type.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).join();
    }

    private static String userRegistered(UUID userId, String username) {
        return """
                {"eventId":"%s","eventType":"UserRegistered","occurredAt":"%s",
                 "payload":{"userId":"%s","username":"%s","email":"x@example.com","registeredAt":"%s","newField":true}}
                """.formatted(UUID.randomUUID(), Instant.now(), userId, username, Instant.now());
    }

    private long walletCount(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM accounts WHERE owner_id = :id").param("id", userId).query(Long.class).single();
    }

    private boolean processed(UUID eventId) {
        return jdbc.sql("SELECT COUNT(*) FROM processed_events WHERE event_id = :id").param("id", eventId)
                .query(Long.class).single() == 1;
    }

    private String readDeadLetter(String key) {
        try (Consumer<String, String> consumer = consumers.createConsumer("test-reader-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of(TOPIC + ".dlq"));
            long deadline = System.currentTimeMillis() + WAIT.toMillis();
            while (System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record.value();
                    }
                }
            }
        }
        throw new AssertionError("No dead letter with key " + key);
    }
}
