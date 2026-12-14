package com.financetracker.notification.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Plays identity-service for banking-core's tests: signs RS256 access tokens with a test key and
 * serves the public key on a local JWKS endpoint, so banking-core verifies tokens exactly as in
 * production (download the key set, match the {@code kid}, check signature and claims).
 */
public final class TestTokens {

    public static final String ISSUER = "finance-tracker-identity";
    public static final String AUDIENCE = "finance-tracker";

    private static final TestTokens INSTANCE = new TestTokens();

    private final RSAKey key;
    private final RSAKey otherKey;
    private final String jwksUri;

    private TestTokens() {
        try {
            key = new RSAKeyGenerator(2048).keyID("test-key").generate();
            otherKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
            jwksUri = startJwksServer(new JWKSet(key.toPublicJWK()).toString());
        } catch (JOSEException | IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public static TestTokens get() {
        return INSTANCE;
    }

    public String jwksUri() {
        return jwksUri;
    }

    public String customer(UUID userId, String username, Instant now) {
        return sign(key, claims(userId, username, now, Duration.ofMinutes(15), ISSUER, AUDIENCE, List.of("CUSTOMER")));
    }

    public String expired(UUID userId, String username, Instant now) {
        return sign(key, claims(userId, username, now.minus(Duration.ofHours(1)), Duration.ofMinutes(15),
                ISSUER, AUDIENCE, List.of("CUSTOMER")));
    }

    /** Same key id, different key: what a forger without the private key would produce. */
    public String signedWithOtherKey(UUID userId, String username, Instant now) {
        return sign(otherKey, claims(userId, username, now, Duration.ofMinutes(15), ISSUER, AUDIENCE, List.of("CUSTOMER")));
    }

    public String withAudience(UUID userId, String username, Instant now, String audience) {
        return sign(key, claims(userId, username, now, Duration.ofMinutes(15), ISSUER, audience, List.of("CUSTOMER")));
    }

    public String withIssuer(UUID userId, String username, Instant now, String issuer) {
        return sign(key, claims(userId, username, now, Duration.ofMinutes(15), issuer, AUDIENCE, List.of("CUSTOMER")));
    }

    /** A token whose second factor was proven at {@code mfaAt} (step-up checks). */
    public String withMfaAt(UUID userId, String username, Instant now, Instant mfaAt) {
        JWTClaimsSet base = claims(userId, username, now, Duration.ofMinutes(15), ISSUER, AUDIENCE, List.of("CUSTOMER"));
        return sign(key, new JWTClaimsSet.Builder(base).claim("mfa_at", mfaAt.getEpochSecond()).build());
    }

    public String withRoles(UUID userId, String username, Instant now, List<String> roles) {
        return sign(key, claims(userId, username, now, Duration.ofMinutes(15), ISSUER, AUDIENCE, roles));
    }

    private static JWTClaimsSet claims(UUID userId, String username, Instant issuedAt, Duration ttl, String issuer,
                                       String audience, List<String> roles) {
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(userId.toString())
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(ttl)))
                .jwtID(UUID.randomUUID().toString())
                .claim("roles", roles)
                .claim("username", username)
                .claim("mfa_at", issuedAt.getEpochSecond())
                .build();
    }

    private static String sign(RSAKey signingKey, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A tiny HTTP server for the JWKS. It is started from a daemon thread, so its own threads
     * are daemons too and never keep the test JVM alive.
     */
    private static String startJwksServer(String jwks) throws IOException, InterruptedException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] body = jwks.getBytes(StandardCharsets.UTF_8);
        server.createContext("/.well-known/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        Thread starter = new Thread(server::start, "jwks-server-starter");
        starter.setDaemon(true);
        starter.start();
        starter.join();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/.well-known/jwks.json";
    }
}
