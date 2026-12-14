package com.financetracker.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import tools.jackson.databind.JsonNode;

/**
 * A completed transfer reaches Kafka through the outbox: written in the transfer's transaction,
 * published by the relay, keyed by the sender so one customer's events stay in order.
 */
class TransferEventsIntegrationTest extends IntegrationTestBase {

    // Boot's factory: it knows the Testcontainers broker (from @ServiceConnection, not a property).
    @Autowired
    ConsumerFactory<String, String> consumers;

    @Test
    void completedTransferIsPublishedToBankingEvents() {
        TestCustomer alice = fundedCustomer(100_000);
        TestCustomer bob = newCustomer();
        String transferId = transfer(alice, bob, 12_000).field("id");

        ConsumerRecord<String, String> record = read("banking.events", alice.id().toString());
        JsonNode event = TestApi.JSON.readTree(record.value());

        assertThat(event.path("eventType").asString()).isEqualTo("TransferCompleted");
        assertThat(new String(record.headers().lastHeader("eventType").value(), StandardCharsets.UTF_8))
                .isEqualTo("TransferCompleted");
        assertThat(new String(record.headers().lastHeader("eventId").value(), StandardCharsets.UTF_8))
                .isEqualTo(event.path("eventId").asString());
        JsonNode payload = event.path("payload");
        assertThat(payload.path("transferId").asString()).isEqualTo(transferId);
        assertThat(payload.path("recipientUsername").asString()).isEqualTo(bob.username());
        assertThat(payload.path("amount").asLong()).isEqualTo(12_000);
        assertThat(payload.path("currency").asString()).isEqualTo("VND");
    }

    @Test
    void aRefusedTransferWritesNoEvent() {
        TestCustomer alice = fundedCustomer(1_000);
        TestCustomer bob = newCustomer();
        assertThat(transfer(alice, bob, 5_000).status()).isEqualTo(422);
        // The outbox row would have been part of the rolled-back transaction.
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox WHERE message_key = :key")
                .param("key", alice.id().toString()).query(Long.class).single()).isZero();
    }

    private ConsumerRecord<String, String> read(String topic, String key) {
        try (Consumer<String, String> consumer = consumers.createConsumer("test-reader-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + Duration.ofSeconds(30).toMillis();
            while (System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("No event on " + topic + " with key " + key);
    }
}
