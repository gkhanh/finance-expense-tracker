package com.financetracker.identity.config;

import com.financetracker.identity.outbox.IdentityEvents;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT1M")
public class MessagingConfig {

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

    /** ShedLock stores its locks in Postgres; database time avoids clock skew between instances. */
    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
