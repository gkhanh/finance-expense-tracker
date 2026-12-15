package com.financetracker.identity.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed configuration under {@code identity.*}. Validated at startup: a missing secret stops the
 * service from starting instead of failing on the first login.
 */
@Validated
@ConfigurationProperties("identity")
public record IdentityProperties(
        @NotBlank String issuer,
        @NotBlank String audience,
        @NotNull Duration accessTokenTtl,
        @NotNull Duration refreshTokenTtl,
        @NotNull Duration loginChallengeTtl,
        @NotNull Duration resetChallengeTtl,
        @Valid @NotNull Jwt jwt,
        @Valid @NotNull Security security,
        @Valid @NotNull Cookie cookie,
        @Valid @NotNull Google google,
        @NotBlank String mailFrom,
        @Valid @NotNull Avatars avatars,
        @Valid @NotNull Kafka kafka,
        @Valid @NotNull RateLimits rateLimits) {

    public record Jwt(String privateKeyPem, String privateKeyLocation, boolean allowEphemeralKey) {}

    /**
     * @param otpPepper         secret mixed into the HMAC of emailed codes, so a database leak
     *                          alone does not allow brute-forcing them offline
     * @param totpEncryptionKey base64 of 32 random bytes (AES-256-GCM) encrypting TOTP secrets
     */
    public record Security(@NotBlank String otpPepper, @NotBlank String totpEncryptionKey) {}

    public record Cookie(boolean secure) {}

    /** Google login is disabled when clientId is blank. */
    public record Google(String clientId) {
        public boolean enabled() {
            return clientId != null && !clientId.isBlank();
        }
    }

    /** @param s3Bucket used instead of the directory when set: instances behind a balancer share it */
    public record Avatars(@NotBlank String directory, String s3Bucket) {
        public boolean inS3() {
            return s3Bucket != null && !s3Bucket.isBlank();
        }
    }

    /** @param retry consumer retries before a message goes to the dead-letter topic */
    public record Kafka(@Min(1) int topicReplicas, @Valid @NotNull Retry retry) {
        public record Retry(@NotNull Duration initialInterval, @Min(0) int maxRetries) {}
    }

    public record RateLimits(
            @Valid @NotNull Limit loginPerAccount,
            @Valid @NotNull Limit loginPerIp,
            @Valid @NotNull Limit otpSendPerIp,
            @Valid @NotNull Limit registerPerIp,
            @Valid @NotNull Limit passwordForgotPerIp,
            @Valid @NotNull Limit passwordForgotPerAccount,
            @Valid @NotNull Limit stepUpPerAccount) {}

    /** At most {@code max} attempts per {@code window}. */
    public record Limit(@Min(1) int max, @NotNull Duration window) {}
}
