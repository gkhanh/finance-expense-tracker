package com.financetracker.core.shared.security;

import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The authenticated customer, taken from the verified access token: {@code sub} is the user's
 * UUID. Ownership checks always use this, never an id sent in the request body or path.
 *
 * @param mfaAt when the user last proved their second factor, or null if the token does not say
 */
public record CurrentUser(UUID id, String username, Instant mfaAt) {

    public static CurrentUser from(Jwt jwt) {
        Object mfaAt = jwt.getClaim("mfa_at");
        return new CurrentUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("username"),
                mfaAt instanceof Number seconds ? Instant.ofEpochSecond(seconds.longValue()) : null);
    }
}
