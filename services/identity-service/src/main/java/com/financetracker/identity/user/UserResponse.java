package com.financetracker.identity.user;

import java.time.Instant;
import java.util.UUID;

/**
 * The only shape in which a user leaves the service. Built field by field from {@link User}, so a
 * new secret column can never leak by accident (old bug #1 returned the whole document).
 */
public record UserResponse(
        UUID id,
        String username,
        String email,
        String role,
        boolean twoFactorEnabled,
        String avatarUrl,
        Instant createdAt) {

    public static UserResponse from(User user) {
        return new UserResponse(
                user.id(),
                user.username(),
                user.email(),
                user.role().name(),
                user.totpEnabled(),
                user.avatarKey() == null ? null : "/api/avatars/" + user.avatarKey(),
                user.createdAt());
    }
}
