package com.financetracker.identity.user;

import java.time.Instant;
import java.util.UUID;

/**
 * A user as stored in the database. This type never leaves the service: controllers return
 * {@link UserResponse}, which has no password hash and no TOTP secret (fixes old bug #1).
 *
 * @param id            immutable UUID; the JWT {@code sub} and the owner id in every other service.
 *                      Ownership never uses the username, which a user could change (old bug #8).
 * @param totpSecretEnc AES-GCM ciphertext of the TOTP secret, or null before enrolment
 * @param totpLastStep  last accepted TOTP time step, used to reject replays of the same code
 */
public record User(
        UUID id,
        String username,
        String email,
        String passwordHash,
        Role role,
        Status status,
        String totpSecretEnc,
        boolean totpEnabled,
        long totpLastStep,
        String avatarKey,
        Instant createdAt) {

    public enum Role { CUSTOMER, FINANCE, ADMIN }

    public enum Status { ACTIVE, LOCKED, CLOSED }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }
}
