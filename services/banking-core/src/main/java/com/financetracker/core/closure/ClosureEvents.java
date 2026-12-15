package com.financetracker.core.closure;

import java.time.Instant;
import java.util.UUID;

/** Events the closure module publishes on {@code banking.events}, keyed by the user id. */
public final class ClosureEvents {

    private ClosureEvents() {}

    /**
     * The wallet is closed for good. identity-service reacts by erasing the user's personal data
     * and ending their sessions, and then tells everyone else with UserClosed.
     */
    public record AccountClosed(UUID userId, Instant closedAt) {
        public static final String TYPE = "AccountClosed";
    }
}
