package com.financetracker.core.deposit;

import java.time.Instant;
import java.util.UUID;

/** Events the deposit module publishes on {@code banking.events}, keyed by the user id. */
public final class DepositEvents {

    private DepositEvents() {}

    /** A bank transfer reached the customer's wallet. */
    public record DepositReceived(UUID depositId, UUID userId, long amount, String currency, String senderName,
                                  Instant receivedAt) {
        public static final String TYPE = "DepositReceived";
    }
}
