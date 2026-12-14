package com.financetracker.identity.token;

import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.user.User;
import com.nimbusds.jose.jwk.RSAKey;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/**
 * Issues short-lived (15 min) RS256 access tokens.
 *
 * <p>Claims: {@code sub} = user UUID (the only identity other services trust),
 * {@code roles}, {@code username} (display only), {@code mfa_at} (when the user last proved a
 * second factor; banking-core uses it for step-up checks in M3), {@code jti} (unique id).
 * Short lifetime limits the damage of a stolen access token, because access tokens cannot be
 * revoked; the long-lived, revocable part is the refresh token.
 */
@Component
public class AccessTokenIssuer {

    private final JwtEncoder encoder;
    private final IdentityProperties properties;
    private final String keyId;
    private final Clock clock;

    public AccessTokenIssuer(JwtEncoder encoder, IdentityProperties properties, RSAKey signingKey, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.keyId = signingKey.getKeyID();
        this.clock = clock;
    }

    public record AccessToken(String value, long expiresInSeconds) {}

    public AccessToken issue(User user, Instant mfaAuthenticatedAt) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(user.id().toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("roles", List.of(user.role().name()))
                .claim("username", user.username())
                .claim("mfa_at", mfaAuthenticatedAt.getEpochSecond())
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new AccessToken(token, properties.accessTokenTtl().toSeconds());
    }
}
