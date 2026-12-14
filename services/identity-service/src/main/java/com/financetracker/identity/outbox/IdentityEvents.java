package com.financetracker.identity.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Events identity-service publishes on {@value #TOPIC}, keyed by userId.
 * They move to {@code libs/common-events} in M2, when banking-core becomes the first consumer.
 */
public final class IdentityEvents {

    public static final String TOPIC = "identity.events";

    private IdentityEvents() {}

    /** A new customer exists. banking-core reacts by opening their wallet (M2). */
    public record UserRegistered(UUID userId, String username, String email, Instant registeredAt) {
        public static final String TYPE = "UserRegistered";
    }
}
