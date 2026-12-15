package com.financetracker.notification.support;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The whole service against real Postgres and Kafka, one shared Spring context. Tests play
 * identity and banking-core by publishing their events; the email job is off and SMTP is a
 * {@link RecordingMailer}, so tests decide when emails are sent and see what was sent.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"notifications.emails.enabled=false", "notifications.kafka.retry.initial-interval=100ms",
                "notifications.kafka.retry.max-retries=2",
                // Spring Boot switches metric exporters off in tests; the metrics test scrapes the endpoint.
                "management.prometheus.metrics.export.enabled=true"})
@Import(IntegrationTestBase.Infrastructure.class)
public abstract class IntegrationTestBase {

    @TestConfiguration(proxyBeanMethods = false)
    static class Infrastructure {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:16.16-alpine");
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafka() {
            return new KafkaContainer("apache/kafka:4.3.2");
        }

        // identity-service and banking-core create these in production.
        @Bean
        NewTopic identityEvents() {
            return TopicBuilder.name("identity.events").partitions(6).replicas(1).build();
        }

        @Bean
        NewTopic bankingEvents() {
            return TopicBuilder.name("banking.events").partitions(6).replicas(1).build();
        }

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        RecordingMailer recordingMailer() {
            return new RecordingMailer();
        }
    }

    @DynamicPropertySource
    static void jwks(DynamicPropertyRegistry registry) {
        registry.add("notifications.security.jwk-set-uri", TestTokens.get()::jwksUri);
    }

    @LocalServerPort
    private int port;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected RecordingMailer mailer;

    protected TestApi api;

    @BeforeEach
    void resetSharedState() {
        api = new TestApi(port);
        clock.reset();
        mailer.failing(false);
        // Earlier tests' unsent emails must not be sent (or fail) in this test's rounds.
        jdbc.sql("UPDATE emails SET next_attempt_at = '2100-01-01T00:00:00Z' WHERE status = 'PENDING'").update();
    }

    /** Publishes an event in the producers' outbox envelope, with id and type also in headers. */
    protected void publish(String topic, UUID eventId, String type, UUID key, String payloadJson) {
        String value = """
                {"eventId":"%s","eventType":"%s","occurredAt":"%s","payload":%s}
                """.formatted(eventId, type, clock.instant(), payloadJson);
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key.toString(), value);
        record.headers().add("eventId", eventId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventType", type.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).join();
    }

    protected void userRegistered(UUID userId, String username, String email) {
        publish("identity.events", UUID.randomUUID(), "UserRegistered", userId, """
                {"userId":"%s","username":"%s","email":"%s","registeredAt":"%s"}
                """.formatted(userId, username, email, clock.instant()));
    }

    protected boolean processed(UUID eventId) {
        return jdbc.sql("SELECT COUNT(*) FROM processed_events WHERE event_id = :id").param("id", eventId)
                .query(Long.class).single() == 1;
    }

    protected long notificationCount(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM notifications WHERE user_id = :id").param("id", userId)
                .query(Long.class).single();
    }

    protected String emailStatus(UUID userId) {
        return jdbc.sql("SELECT status FROM emails WHERE user_id = :id").param("id", userId).query(String.class).single();
    }

    protected static String unique(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }
}
