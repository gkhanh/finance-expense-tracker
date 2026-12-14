package com.financetracker.notification.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Typed configuration under {@code notifications.*}, validated at startup. */
@Validated
@ConfigurationProperties("notifications")
public record NotificationProperties(
        @Valid @NotNull Security security,
        @NotBlank String mailFrom,
        @Valid @NotNull Emails emails,
        @Valid @NotNull Kafka kafka) {

    public record Security(@NotBlank String jwkSetUri, @NotBlank String issuer, @NotBlank String audience) {}

    /**
     * @param enabled     the sender job; tests call {@code EmailSender.sendDue()} themselves
     * @param maxAttempts after this many failed sends an email is FAILED (the feed still has it)
     */
    public record Emails(boolean enabled, @Min(100) long intervalMs, @Min(1) int maxAttempts) {}

    public record Kafka(@Min(1) int topicReplicas, @Valid @NotNull Retry retry) {
        public record Retry(@NotNull Duration initialInterval, @Min(0) int maxRetries) {}
    }
}
