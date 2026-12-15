package com.financetracker.banksim.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Validated at startup: a missing API key or webhook secret stops the simulator with a clear message. */
@Validated
@ConfigurationProperties(prefix = "bank")
public record BankProperties(
        @NotBlank String name,
        @NotBlank String apiKey,
        @Valid @NotNull Webhook webhook,
        @Valid @NotNull Jobs jobs,
        @Valid @NotNull Chaos chaos) {

    public record Webhook(@NotBlank String url, @NotBlank String secret) {}

    public record Jobs(boolean enabled, @Min(50) long intervalMs) {}

    /**
     * Failure injection.
     *
     * @param payoutFailureRate share of payouts that fail when they settle (0.0–1.0)
     * @param settleDelayMs     time between accepting a payout and settling it
     * @param responseDelayMs   wait <b>after</b> committing a payout before answering: the caller
     *                          times out although the bank already has the payout
     * @param duplicateWebhooks send every webhook twice
     * @param shuffleWebhooks   send due webhooks in random order
     * @param loseWebhooks      book incoming transfers but never report them: only
     *                          reconciliation can find the difference
     */
    public record Chaos(
            @DecimalMin("0.0") @DecimalMax("1.0") double payoutFailureRate,
            @Min(0) long settleDelayMs,
            @Min(0) long responseDelayMs,
            boolean duplicateWebhooks,
            boolean shuffleWebhooks,
            boolean loseWebhooks) {}
}
