package com.financetracker.notification.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.financetracker.notification.support.IntegrationTestBase;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailMetricsIntegrationTest extends IntegrationTestBase {

    private double metric(String name) {
        return api.get("/actuator/prometheus").send().text().lines()
                .filter(line -> line.startsWith(name + "{")).findFirst()
                .map(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1))).orElseThrow();
    }

    @Test
    void waitingEmailsAndDeadLettersAreVisible() {
        UUID maya = UUID.randomUUID();
        publish("banking.events", UUID.randomUUID(), "DepositReceived", maya, """
                {"userId":"%s","amount":1000,"currency":"VND","senderName":"A"}""".formatted(maya));
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("SELECT COUNT(*) FROM emails WHERE user_id = :id")
                .param("id", maya).query(Long.class).single() == 1);
        clock.advance(Duration.ofMinutes(20));

        assertThat(metric("emails_oldest_pending_age_seconds")).isGreaterThanOrEqualTo(1200);
        assertThat(metric("emails_failed")).isGreaterThanOrEqualTo(0);

        double before = deadLetters();
        publish("banking.events", UUID.randomUUID(), "DepositReceived", maya, "{}");
        await().atMost(Duration.ofSeconds(30)).until(() -> deadLetters() == before + 1);
    }

    private double deadLetters() {
        return api.get("/actuator/prometheus").send().text().lines()
                .filter(line -> line.startsWith("events_dead_lettered_total{") && line.contains("banking.events"))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1))).sum();
    }
}
