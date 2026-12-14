package com.financetracker.identity.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Plays Google in tests: signs ID tokens with its own RSA key. The application under test gets a
 * {@code GoogleIdTokenDecoder} that trusts this key instead of Google's, with the same validators.
 */
public final class FakeGoogle {

    public static final String CLIENT_ID = "test-client.apps.googleusercontent.com";
    public static final RSAKey KEY = generate();

    private FakeGoogle() {}

    public static Token token(String email) {
        return new Token(email);
    }

    /** A builder for one ID token; defaults describe a valid token for our client. */
    public static final class Token {
        private String subject = "google-" + UUID.randomUUID();
        private final String email;
        private boolean emailVerified = true;
        private String audience = CLIENT_ID;
        private String issuer = "https://accounts.google.com";
        private Instant issuedAt;
        private Duration lifetime = Duration.ofHours(1);
        private RSAKey signingKey = KEY;

        private Token(String email) {
            this.email = email;
        }

        public Token subject(String value) {
            subject = value;
            return this;
        }

        public Token emailVerified(boolean value) {
            emailVerified = value;
            return this;
        }

        public Token audience(String value) {
            audience = value;
            return this;
        }

        public Token issuer(String value) {
            issuer = value;
            return this;
        }

        public Token issuedAt(Instant value) {
            issuedAt = value;
            return this;
        }

        public Token signedWith(RSAKey value) {
            signingKey = value;
            return this;
        }

        public String subject() {
            return subject;
        }

        public String sign(Instant now) {
            Instant iat = issuedAt != null ? issuedAt : now;
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(audience)
                    .subject(subject)
                    .claim("email", email)
                    .claim("email_verified", emailVerified)
                    .issueTime(Date.from(iat))
                    .expirationTime(Date.from(iat.plus(lifetime)))
                    .build();
            try {
                SignedJWT jwt = new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
                jwt.sign(new RSASSASigner(signingKey));
                return jwt.serialize();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static RSAKey generate() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
