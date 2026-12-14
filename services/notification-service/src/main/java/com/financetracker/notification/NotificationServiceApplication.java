package com.financetracker.notification;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * notification-service: turns banking and identity events into an in-app feed and emails.
 * Nothing in the money path calls it, so an email outage never slows a payment (ADR-001).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class NotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }

    /** All "now" values come from this clock, so tests can move time (email backoff). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
