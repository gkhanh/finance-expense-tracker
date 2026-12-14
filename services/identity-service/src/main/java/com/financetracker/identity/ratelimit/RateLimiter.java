package com.financetracker.identity.ratelimit;

import com.financetracker.identity.config.IdentityProperties.Limit;
import com.financetracker.identity.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fixed-window rate limiter backed by Redis, so the limit is shared by every instance of the
 * service (an in-memory counter would let an attacker spread attempts across instances).
 *
 * <p>Key layout: {@code rl:<bucket>:<sha256(subject)>:<window-number>}. The subject (an email or
 * IP) is hashed so Redis never holds personal data. The key is created with its TTL before it is
 * incremented, so a crash can never leave a counter that blocks someone forever.
 *
 * <p><b>Fails open:</b> if Redis is down, requests are allowed and a warning is logged. Login stays
 * available, and codes stay protected by the per-challenge attempt counter in Postgres.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RateLimiter(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** Counts one attempt; throws HTTP 429 with {@code Retry-After} if the limit is exceeded. */
    public void check(String bucket, String subject, Limit limit) {
        if (subject == null || subject.isBlank()) {
            return;
        }
        long windowMillis = limit.window().toMillis();
        long now = clock.millis();
        long windowNumber = now / windowMillis;
        String key = "rl:" + bucket + ":" + sha256(subject.toLowerCase()) + ":" + windowNumber;
        try {
            redis.opsForValue().setIfAbsent(key, "0", limit.window());
            Long count = redis.opsForValue().increment(key);
            if (count != null && count > limit.max()) {
                Duration retryAfter = Duration.ofMillis((windowNumber + 1) * windowMillis - now);
                throw ApiException.tooManyRequests(retryAfter);
            }
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Rate limiter unavailable, allowing request (bucket={}): {}", bucket, e.toString());
        }
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
