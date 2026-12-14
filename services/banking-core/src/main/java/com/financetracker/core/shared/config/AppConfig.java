package com.financetracker.core.shared.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    /** All "now" values come from this clock, so tests can move time (daily limits, cursors). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
