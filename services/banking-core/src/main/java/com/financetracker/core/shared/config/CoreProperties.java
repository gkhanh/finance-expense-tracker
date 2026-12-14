package com.financetracker.core.shared.config;

import com.financetracker.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Typed configuration under {@code banking.*}, validated at startup. */
@Validated
@ConfigurationProperties("banking")
public record CoreProperties(
        @Valid @NotNull Security security,
        @Valid @NotNull Limits limits,
        @Valid @NotNull Sandbox sandbox,
        @Valid @NotNull Kafka kafka) {

    /** Where and how to verify identity-service's access tokens. */
    public record Security(@NotBlank String jwkSetUri, @NotBlank String issuer, @NotBlank String audience) {}

    /**
     * Transfer limits in ₫.
     *
     * @param zone time zone in which "today" is counted for the daily limit
     */
    public record Limits(@Positive long minTransfer, @Positive long maxTransfer, @Positive long dailyOutgoing,
                         @NotNull ZoneId zone) {
        public Money min() {
            return Money.vnd(minTransfer);
        }

        public Money max() {
            return Money.vnd(maxTransfer);
        }

        public Money daily() {
            return Money.vnd(dailyOutgoing);
        }
    }

    /** Demo money for local runs (off unless enabled). */
    public record Sandbox(boolean enabled, @Positive long maxTopUp) {
        public Money max() {
            return Money.vnd(maxTopUp);
        }
    }

    /**
     * @param retry consumer retries before a message goes to the dead-letter topic
     */
    public record Kafka(@Min(1) int topicReplicas, @Valid @NotNull Retry retry) {
        public record Retry(@NotNull Duration initialInterval, @Min(0) int maxRetries) {}
    }
}
