package com.financetracker.core.shared.messaging;

import com.financetracker.core.shared.config.CoreProperties;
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

/** Kafka topics, consumer error handling (retry, then dead-letter topic) and ShedLock. */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT1M")
public class MessagingConfig {

    public static final String BANKING_EVENTS = "banking.events";
    public static final String DLQ_SUFFIX = ".dlq";

    private static final Logger log = LoggerFactory.getLogger(MessagingConfig.class);

    /** The topic banking-core produces; Spring's KafkaAdmin creates it at startup if missing. */
    @Bean
    NewTopic bankingEventsTopic(CoreProperties properties) {
        return TopicBuilder.name(BANKING_EVENTS).partitions(6).replicas(properties.kafka().topicReplicas()).build();
    }

    /** Dead letters of identity.events (we are the only one writing there). Same partition count. */
    @Bean
    NewTopic identityEventsDeadLetterTopic(CoreProperties properties) {
        return TopicBuilder.name("identity.events" + DLQ_SUFFIX).partitions(6)
                .replicas(properties.kafka().topicReplicas()).build();
    }

    /**
     * What happens when a listener throws:
     * <ol>
     *   <li>retry the same record with exponential backoff (e.g. 0.5 s, 1 s, 2 s, 4 s): a database
     *       restart or a deadlock victim usually succeeds on a retry;</li>
     *   <li>then publish it to {@code <topic>.dlq}, same key and partition, with the exception in
     *       the headers, and move on. One poison message must not block the partition forever;
     *       an operator can inspect the DLQ and replay it after a fix;</li>
     *   <li>{@link MalformedEventException} skips the retries: it can never succeed.</li>
     * </ol>
     * Spring Boot applies this bean to every {@code @KafkaListener}.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka, CoreProperties properties,
                                          MeterRegistry metrics) {
        // Registered at 0 now: Prometheus cannot see an increase of a counter that starts at 1.
        Stream.of("identity.events").forEach(topic -> metrics.counter("events.dead.lettered", "topic", topic));
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> {
                    log.error("Sending {}-{}@{} to the dead-letter topic: {}", record.topic(), record.partition(),
                            record.offset(), exception.toString());
                    metrics.counter("events.dead.lettered", "topic", record.topic()).increment();
                    return new TopicPartition(record.topic() + DLQ_SUFFIX, record.partition());
                });
        CoreProperties.Kafka.Retry retry = properties.kafka().retry();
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
