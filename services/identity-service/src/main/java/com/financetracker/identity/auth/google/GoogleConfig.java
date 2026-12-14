package com.financetracker.identity.auth.google;

import com.financetracker.identity.config.IdentityProperties;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GoogleConfig {

    /** Created even when Google login is off: nothing is fetched until the first token arrives. */
    @Bean
    GoogleIdTokenDecoder googleIdTokenDecoder(IdentityProperties properties, Clock clock) {
        return GoogleIdTokenDecoder.forGoogle(properties.google().clientId(), clock);
    }
}
