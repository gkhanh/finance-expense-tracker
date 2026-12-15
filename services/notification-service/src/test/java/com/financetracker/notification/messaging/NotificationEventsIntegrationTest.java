package com.financetracker.notification.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.financetracker.notification.email.EmailSender;
import com.financetracker.notification.support.IntegrationTestBase;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;

/** Events in, notifications and queued emails out, against a real Kafka and Postgres. */
class NotificationEventsIntegrationTest extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    EmailSender emails;

    @Autowired
    ConsumerFactory<String, String> consumers;

    private UUID transfer(UUID eventId, UUID sender, String senderName, UUID recipient, String recipientName, long amount) {
        publish("banking.events", eventId, "TransferCompleted", sender, """
                {"transferId":"%s","senderId":"%s","senderUsername":"%s","recipientId":"%s",
                 "recipientUsername":"%s","amount":%d,"currency":"VND","completedAt":"%s"}
                """.formatted(UUID.randomUUID(), sender, senderName, recipient, recipientName, amount, clock.instant()));
        return eventId;
    }

    @Test
    void aTransferNotifiesBothSidesAndEmailsThem() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        String aliceMail = unique("alice") + "@example.com";
        String bobMail = unique("bob") + "@example.com";
        userRegistered(alice, "alice", aliceMail);
        userRegistered(bob, "bob", bobMail);
        // identity.events and banking.events are not ordered with each other: wait for the
        // addresses, so the first send round already has them (the frozen clock would otherwise
        // keep a retried email waiting forever).
        await().atMost(WAIT).until(() -> jdbc.sql("SELECT COUNT(*) FROM recipients WHERE user_id IN (:a, :b)")
                .param("a", alice).param("b", bob).query(Long.class).single() == 2);
        UUID event = transfer(UUID.randomUUID(), alice, "alice", bob, "bob", 1_250_000);

        await().atMost(WAIT).until(() -> processed(event));
        assertThat(jdbc.sql("SELECT title FROM notifications WHERE user_id = :id").param("id", alice)
                .query(String.class).single()).isEqualTo("You sent 1.250.000 ₫");
        assertThat(jdbc.sql("SELECT body FROM notifications WHERE user_id = :id").param("id", bob)
                .query(String.class).single()).isEqualTo("@alice sent you 1.250.000 ₫.");

        emails.sendDue();
        assertThat(mailer.sentTo(bobMail)).hasSize(1);
        assertThat(mailer.sentTo(aliceMail)).singleElement().satisfies(m -> assertThat(m.subject()).isEqualTo("You sent 1.250.000 ₫"));
        assertThat(emailStatus(bob)).isEqualTo("SENT");
    }

    @Test
    void aDuplicateEventNotifiesOnce() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        transfer(event, alice, "alice", bob, "bob", 10_000);
        transfer(event, alice, "alice", bob, "bob", 10_000);
        // A later event on the same key (same partition) proves both copies were consumed.
        UUID marker = transfer(UUID.randomUUID(), alice, "alice", bob, "bob", 20_000);

        await().atMost(WAIT).until(() -> processed(marker));
        assertThat(notificationCount(alice)).isEqualTo(2);   // 10,000 once + 20,000
        assertThat(notificationCount(bob)).isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM emails WHERE user_id = :id").param("id", bob)
                .query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void aClosedUserIsForgotten() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        userRegistered(alice, "alice", unique("alice") + "@example.com");
        UUID event = transfer(UUID.randomUUID(), alice, "alice", bob, "bob", 10_000);
        await().atMost(WAIT).until(() -> processed(event));

        UUID closed = UUID.randomUUID();
        publish("identity.events", closed, "UserClosed", alice, """
                {"userId":"%s","username":"closed_1234","closedAt":"%s"}
                """.formatted(alice, clock.instant()));
        await().atMost(WAIT).until(() -> processed(closed));

        for (String table : List.of("recipients", "notifications", "emails")) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE user_id = :id").param("id", alice)
                    .query(Long.class).single()).as(table).isZero();
        }
        assertThat(notificationCount(bob)).isEqualTo(1);
    }

    @Test
    void emailWaitsForTheRecipientAddress() {
        UUID carol = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        // The deposit overtakes UserRegistered: different topics have no order between them.
        publish("banking.events", event, "DepositReceived", carol, """
                {"depositId":"%s","userId":"%s","amount":500000,"currency":"VND","senderName":"NGUYEN VAN A",
                 "receivedAt":"%s"}
                """.formatted(UUID.randomUUID(), carol, clock.instant()));
        await().atMost(WAIT).until(() -> processed(event));
        assertThat(notificationCount(carol)).as("the feed does not wait").isEqualTo(1);

        emails.sendDue();
        assertThat(emailStatus(carol)).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT last_error FROM emails WHERE user_id = :id").param("id", carol)
                .query(String.class).single()).isEqualTo("No email address yet");

        String carolMail = unique("carol") + "@example.com";
        userRegistered(carol, "carol", carolMail);
        await().atMost(WAIT).until(() -> jdbc.sql("SELECT COUNT(*) FROM recipients WHERE user_id = :id")
                .param("id", carol).query(Long.class).single() == 1);
        clock.advance(Duration.ofSeconds(2));
        emails.sendDue();

        assertThat(emailStatus(carol)).isEqualTo("SENT");
        assertThat(mailer.sentTo(carolMail)).singleElement()
                .satisfies(m -> assertThat(m.body()).contains("500.000 ₫ from NGUYEN VAN A"));
    }

    @Test
    void withdrawalResultsAreNotified() {
        UUID dave = UUID.randomUUID();
        UUID failed = UUID.randomUUID();
        publish("banking.events", UUID.randomUUID(), "WithdrawalCompleted", dave, """
                {"withdrawalId":"%s","userId":"%s","amount":200000,"currency":"VND","completedAt":"%s"}
                """.formatted(UUID.randomUUID(), dave, clock.instant()));
        publish("banking.events", failed, "WithdrawalFailed", dave, """
                {"withdrawalId":"%s","userId":"%s","amount":100000,"currency":"VND","reason":"Beneficiary account closed",
                 "failedAt":"%s"}
                """.formatted(UUID.randomUUID(), dave, clock.instant()));

        await().atMost(WAIT).until(() -> processed(failed));
        List<String> kinds = jdbc.sql("SELECT kind FROM notifications WHERE user_id = :id ORDER BY kind")
                .param("id", dave).query(String.class).list();
        assertThat(kinds).containsExactly("WITHDRAWAL_COMPLETED", "WITHDRAWAL_FAILED");
        assertThat(jdbc.sql("SELECT body FROM notifications WHERE user_id = :id AND kind = 'WITHDRAWAL_FAILED'")
                .param("id", dave).query(String.class).single())
                .contains("Beneficiary account closed").contains("The money is back in your wallet");
    }

    @Test
    void unknownEventsAreIgnored() {
        UUID erin = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        publish("banking.events", event, "WithdrawalRequested", erin, """
                {"withdrawalId":"%s","userId":"%s","amount":1,"currency":"VND"}
                """.formatted(UUID.randomUUID(), erin));

        await().atMost(WAIT).until(() -> processed(event));
        assertThat(notificationCount(erin)).isZero();
    }

    @Test
    void malformedMessageGoesToTheDeadLetterTopic() {
        String key = "malformed-" + UUID.randomUUID();
        kafka.send(new ProducerRecord<>("banking.events", key, "this is not json")).join();

        try (Consumer<String, String> consumer = consumers.createConsumer("test-reader-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of("banking.events.notification.dlq"));
            long deadline = System.currentTimeMillis() + WAIT.toMillis();
            while (System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        assertThat(record.value()).isEqualTo("this is not json");
                        return;
                    }
                }
            }
        }
        throw new AssertionError("No dead letter with key " + key);
    }
}
