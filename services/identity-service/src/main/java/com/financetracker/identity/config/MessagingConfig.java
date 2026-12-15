package com.financetracker.identity.config;

import com.financetracker.identity.messaging.MalformedEventException;
import com.financetracker.identity.outbox.IdentityEvents;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.stream.Stream;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/** Kafka topics, consumer error handling (retry with backoff, then a dead-letter topic) and ShedLock. */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT1M")
public class MessagingConfig {

    public static final String BANKING_EVENTS = "banking.events";
    /** Per consumer group, like notification-service's: each service replays its own dead letters. */
    public static final String DLQ_SUFFIX = ".identity.dlq";

    private static final Logger log = LoggerFactory.getLogger(MessagingConfig.class);

    /**
     * The producer owns its topic definition; Spring's KafkaAdmin creates it at startup if missing.
     * 6 partitions = up to 6 parallel consumers per group, while one user's events stay in order.
     */
    @Bean
    NewTopic identityEventsTopic(IdentityProperties properties) {
        return TopicBuilder.name(IdentityEvents.TOPIC)
                .partitions(6)
                .replicas(properties.kafka().topicReplicas())
                .build();
    }

    @Bean
    NewTopic bankingEventsDeadLetters(IdentityProperties properties) {
        return TopicBuilder.name(BANKING_EVENTS + DLQ_SUFFIX)
                .partitions(6)
                .replicas(properties.kafka().topicReplicas())
                .build();
    }

    /** Same policy as banking-core: retry transient errors, dead-letter the rest; malformed at once. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka, IdentityProperties properties,
                                          MeterRegistry metrics) {
        // Registered at 0 now: Prometheus cannot see an increase of a counter that starts at 1.
        Stream.of(BANKING_EVENTS).forEach(topic -> metrics.counter("events.dead.lettered", "topic", topic));
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> {
                    log.error("Sending {}-{}@{} to the dead-letter topic: {}", record.topic(), record.partition(),
                            record.offset(), exception.toString());
                    metrics.counter("events.dead.lettered", "topic", record.topic()).increment();
                    return new TopicPartition(record.topic() + DLQ_SUFFIX, record.partition());
                });
        IdentityProperties.Kafka.Retry retry = properties.kafka().retry();
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(retry.maxRetries());
        backOff.setInitialInterval(retry.initialInterval().toMillis());
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(retry.initialInterval().toMillis() * 8);
        DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters, backOff);
        handler.addNotRetryableExceptions(MalformedEventException.class);
        return handler;
    }

    /** ShedLock stores its locks in Postgres; database time avoids clock skew between instances. */
    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
