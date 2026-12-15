package com.financetracker.identity.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Events identity-service publishes on {@value #TOPIC}, keyed by userId, so one user's events
 * stay in order. Consumers have no shared event library: each reads the fields it needs.
 */
public final class IdentityEvents {

    public static final String TOPIC = "identity.events";

    private IdentityEvents() {}

    /** A new customer exists. banking-core reacts by opening their wallet (M2). */
    public record UserRegistered(UUID userId, String username, String email, Instant registeredAt) {
        public static final String TYPE = "UserRegistered";
    }

    /**
     * The user closed their account and their personal data is gone here. Consumers erase theirs.
     *
     * @param username the meaningless name that replaces the old one
     */
    public record UserClosed(UUID userId, String username, Instant closedAt) {
        public static final String TYPE = "UserClosed";
    }
}
