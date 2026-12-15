package com.financetracker.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.notification.feed.Notifications;
import com.financetracker.notification.recipient.Recipients;
import com.financetracker.notification.support.IntegrationTestBase;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The email outbox relay: retries with backoff while SMTP fails, gives up after the limit. */
class EmailSenderIntegrationTest extends IntegrationTestBase {

    @Autowired
    EmailSender sender;

    @Autowired
    Notifications notifications;

    @Autowired
    Recipients recipients;

    @Autowired
    TransactionTemplate transactions;

    private UUID queued(String email) {
        UUID user = UUID.randomUUID();
        recipients.upsert(user, "user", email, clock.instant());
        transactions.executeWithoutResult(tx -> notifications.add(user, UUID.randomUUID(), "TEST", "Hello", "Body"));
        return user;
    }

    private int attempts(UUID user) {
        return jdbc.sql("SELECT attempts FROM emails WHERE user_id = :id").param("id", user).query(Integer.class).single();
    }

    @Test
    void aFailedSendIsRetriedLater() {
        String address = unique("retry") + "@example.com";
        UUID user = queued(address);
        mailer.failing(true);

        sender.sendDue();
        assertThat(emailStatus(user)).isEqualTo("PENDING");
        assertThat(attempts(user)).isEqualTo(1);

        mailer.failing(false);
        sender.sendDue();                          // backoff (1 s) not over: not tried
        assertThat(attempts(user)).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        sender.sendDue();
        assertThat(emailStatus(user)).isEqualTo("SENT");
        assertThat(mailer.sentTo(address)).hasSize(1);
    }

    /** Found by the load test: one batch per run was 25 emails a second, however fast the mail server. */
    @Test
    void aBacklogIsSentInOneRunAndNothingTwice() {
        List<String> addresses = IntStream.range(0, 120).mapToObj(i -> unique("backlog") + "@example.com").toList();
        addresses.forEach(this::queued);

        sender.sendAllDue();

        assertThat(addresses).allSatisfy(address -> assertThat(mailer.sentTo(address)).hasSize(1));
    }

    @Test
    void givesUpAfterTheAttemptLimit() {
        UUID user = queued(unique("dead") + "@example.com");
        mailer.failing(true);

        for (int i = 0; i < 8; i++) {
            sender.sendDue();
            clock.advance(Duration.ofMinutes(11));   // past any backoff
        }

        assertThat(emailStatus(user)).isEqualTo("FAILED");
        assertThat(attempts(user)).isEqualTo(8);
        assertThat(notificationCount(user)).as("the feed keeps it").isEqualTo(1);
    }
}
