package com.financetracker.core.shared.config;

import com.financetracker.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Typed configuration under {@code banking.*}, validated at startup. */
@Validated
@ConfigurationProperties("banking")
public record CoreProperties(
        @Valid @NotNull Security security,
        @Valid @NotNull Limits limits,
        @Valid @NotNull Sandbox sandbox,
        @Valid @NotNull Kafka kafka,
        @Valid @NotNull StepUp stepUp,
        @Valid @NotNull Bank bank,
        @Valid @NotNull Withdrawals withdrawals) {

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

    /**
     * When money may only leave with a fresh second factor.
     *
     * @param threshold amounts (₫) from here on need it, for transfers and withdrawals alike
     * @param maxAge    how long ago it may have been proven
     */
    public record StepUp(@Positive long threshold, @NotNull Duration maxAge) {}

    /** Demo money for local runs (off unless enabled). */
    public record Sandbox(boolean enabled, @Positive long maxTopUp) {
        public Money max() {
            return Money.vnd(maxTopUp);
        }
    }

    /**
     * The partner bank (bank-simulator locally).
     *
     * @param apiKey           sent as {@code Authorization: Bearer} on every call
     * @param webhookSecret    HMAC key of the webhooks the bank sends us
     * @param webhookSecretPrevious also accepted while the key is being changed; empty otherwise
     * @param timeout          read timeout of a call; after it the answer is unknown, not "no"
     * @param webhookTolerance how far a webhook's signed timestamp may be from our clock
     */
    public record Bank(@NotBlank String baseUrl, @NotBlank String apiKey, @NotBlank String webhookSecret,
                       String webhookSecretPrevious, @NotNull Duration timeout, @NotNull Duration webhookTolerance) {
        /** During a rotation the bank may still sign with the old key. */
        public List<String> webhookSecrets() {
            return webhookSecretPrevious == null || webhookSecretPrevious.isBlank()
                    ? List.of(webhookSecret) : List.of(webhookSecret, webhookSecretPrevious);
        }
    }

    /**
     * Withdrawal rules (₫) and the background jobs that drive payouts.
     *
     * @param jobsEnabled     the dispatcher and the stuck job; tests run them by hand instead
     * @param stuckAfter      a SENT withdrawal older than this is checked with the bank
     */
    public record Withdrawals(@Positive long min, @Positive long max, boolean jobsEnabled,
                              @Positive long dispatchIntervalMs, @NotNull Duration stuckAfter) {
        public Money minAmount() {
            return Money.vnd(min);
        }

        public Money maxAmount() {
            return Money.vnd(max);
        }
    }

    /**
     * @param retry consumer retries before a message goes to the dead-letter topic
     */
    public record Kafka(@Min(1) int topicReplicas, @Valid @NotNull Retry retry) {
        public record Retry(@NotNull Duration initialInterval, @Min(0) int maxRetries) {}
    }
}
