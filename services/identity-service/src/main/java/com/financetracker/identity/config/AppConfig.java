package com.financetracker.identity.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class AppConfig {

    /** All "now" values come from this clock, so tests can move time forward (expiry tests). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * bcrypt by default, with a {@code {bcrypt}} prefix on each hash, so the algorithm can be
     * upgraded later (e.g. to Argon2) without breaking existing hashes.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
