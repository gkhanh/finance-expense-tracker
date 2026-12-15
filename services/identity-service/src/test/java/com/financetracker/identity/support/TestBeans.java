package com.financetracker.identity.support;

import com.financetracker.identity.auth.google.GoogleIdTokenDecoder;
import com.nimbusds.jose.JOSEException;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Replaces the real clock, mailer and Google key source in integration tests. */
@TestConfiguration(proxyBeanMethods = false)
public class TestBeans {

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }

    /** banking-core creates this topic in production. */
    @Bean
    NewTopic bankingEvents() {
        return TopicBuilder.name("banking.events").partitions(6).replicas(1).build();
    }

    @Bean
    @Primary
    RecordingMailer recordingMailer() {
        return new RecordingMailer();
    }

    /** Same validators as production; only the trusted key is FakeGoogle's instead of Google's JWKS. */
    @Bean
    @Primary
    GoogleIdTokenDecoder fakeGoogleDecoder(MutableClock clock) throws JOSEException {
        return new GoogleIdTokenDecoder(
                NimbusJwtDecoder.withPublicKey(FakeGoogle.KEY.toRSAPublicKey()).build(), FakeGoogle.CLIENT_ID, clock);
    }
}
