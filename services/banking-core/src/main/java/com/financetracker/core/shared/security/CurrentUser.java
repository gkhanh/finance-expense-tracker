package com.financetracker.core.shared.security;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The authenticated customer, taken from the verified access token: {@code sub} is the user's
 * UUID. Ownership checks always use this, never an id sent in the request body or path.
 */
public record CurrentUser(UUID id, String username) {

    public static CurrentUser from(Jwt jwt) {
        return new CurrentUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("username"));
    }
}
