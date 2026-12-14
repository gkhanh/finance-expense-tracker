package com.financetracker.core.transfer;

import java.time.Instant;
import java.util.UUID;

/** Events the transfer module publishes on {@code banking.events}, keyed by the sender's user id. */
public final class TransferEvents {

    private TransferEvents() {}

    /** A P2P transfer committed. notification-service (M4) tells both customers. */
    public record TransferCompleted(UUID transferId, UUID senderId, String senderUsername, UUID recipientId,
                                    String recipientUsername, long amount, String currency, Instant completedAt) {
        public static final String TYPE = "TransferCompleted";
    }
}
