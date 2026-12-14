package com.financetracker.identity.auth.google;

import com.financetracker.identity.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Verifies Google ID tokens (the JWT the "Sign in with Google" button gives the browser).
 *
 * <p>Fixes old bug #5, which accepted any Google-signed token. A token proves who the user is
 * only if <em>all</em> of these hold:
 * <ul>
 *   <li>signature valid for one of Google's current keys (fetched from Google's JWKS and cached);</li>
 *   <li>{@code iss} is Google;</li>
 *   <li>{@code aud} is <b>our</b> client id: otherwise any other website that uses Google
 *       sign-in could replay its users' tokens to log in here as them;</li>
 *   <li>not expired;</li>
 *   <li>{@code email_verified} is true (checked by the caller, to give a clearer error).</li>
 * </ul>
 *
 * <p>Spring Security's Nimbus decoder does the JWKS download, caching and signature check, so
 * no Google client library is needed.
 */
public class GoogleIdTokenDecoder {

    static final String GOOGLE_JWKS = "https://www.googleapis.com/oauth2/v3/certs";
    static final Set<String> GOOGLE_ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");

    private final NimbusJwtDecoder decoder;

    public GoogleIdTokenDecoder(NimbusJwtDecoder decoder, String clientId, Clock clock) {
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ofSeconds(60));
        timestamps.setClock(clock);
        JwtClaimValidator<Object> issuer = new JwtClaimValidator<>(
                JwtClaimNames.ISS, iss -> iss != null && GOOGLE_ISSUERS.contains(iss.toString()));
        JwtClaimValidator<Collection<String>> audience = new JwtClaimValidator<>(
                JwtClaimNames.AUD, aud -> aud != null && aud.contains(clientId));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, issuer, audience));
        this.decoder = decoder;
    }

    /** The production decoder, using Google's published keys. */
    public static GoogleIdTokenDecoder forGoogle(String clientId, Clock clock) {
        return new GoogleIdTokenDecoder(NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWKS).build(), clientId, clock);
    }

    public GoogleIdentity decode(String idToken) {
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (JwtException e) {
            throw ApiException.unauthorized("invalid_google_token", "Google sign-in failed. Please try again.");
        }
        String email = jwt.getClaimAsString("email");
        if (jwt.getSubject() == null || email == null || email.isBlank()) {
            throw ApiException.unauthorized("invalid_google_token", "Google sign-in failed. Please try again.");
        }
        Object verified = jwt.getClaim("email_verified");
        boolean emailVerified = Boolean.TRUE.equals(verified) || "true".equals(String.valueOf(verified));
        return new GoogleIdentity(jwt.getSubject(), email, emailVerified);
    }

    /** {@code subject} is Google's stable user id; the email can change, the subject never does. */
    public record GoogleIdentity(String subject, String email, boolean emailVerified) {}
}
