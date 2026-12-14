package com.financetracker.identity.ratelimit;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.financetracker.identity.config.IdentityProperties.Limit;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** The counting itself is covered by integration tests against real Redis. */
class RateLimiterTest {

    @Test
    @SuppressWarnings("unchecked")
    void failsOpenWhenRedisIsDown() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        RateLimiter limiter = new RateLimiter(redis, Clock.systemUTC());

        // Availability over strictness: login keeps working; codes stay protected by the
        // per-challenge attempt counter in Postgres.
        assertThatCode(() -> limiter.check("login-ip", "10.0.0.1", new Limit(1, Duration.ofMinutes(1))))
                .doesNotThrowAnyException();
    }

    @Test
    void blankSubjectIsNotCounted() {
        RateLimiter limiter = new RateLimiter(mock(StringRedisTemplate.class), Clock.systemUTC());
        assertThatCode(() -> limiter.check("login-ip", " ", new Limit(1, Duration.ofMinutes(1))))
                .doesNotThrowAnyException();
    }
}
