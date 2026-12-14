package com.financetracker.core.withdrawal;

import java.time.Instant;
import java.util.UUID;

/** Events the withdrawal module publishes on {@code banking.events}, keyed by the user id. */
public final class WithdrawalEvents {

    private WithdrawalEvents() {}

    /** The money left the wallet and waits in transit for the bank. */
    public record WithdrawalRequested(UUID withdrawalId, UUID userId, long amount, String currency,
                                      Instant requestedAt) {
        public static final String TYPE = "WithdrawalRequested";
    }

    /** The bank paid the customer's bank account. */
    public record WithdrawalCompleted(UUID withdrawalId, UUID userId, long amount, String currency,
                                      Instant completedAt) {
        public static final String TYPE = "WithdrawalCompleted";
    }

    /** The payout failed; the money is back in the wallet. */
    public record WithdrawalFailed(UUID withdrawalId, UUID userId, long amount, String currency, String reason,
                                   Instant failedAt) {
        public static final String TYPE = "WithdrawalFailed";
    }
}
