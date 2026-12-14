package com.financetracker.identity.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SessionIntegrationTest extends IntegrationTestBase {

    @Nested
    class AccessTokens {

        @Test
        void accessTokenOpensTheProfileWithoutSecrets() {
            LoggedIn session = registerAndLogin();
            Response me = api.get("/api/users/me").bearer(session.accessToken()).send();

            assertThat(me.status()).isEqualTo(200);
            assertThat(me.field("id")).isEqualTo(session.user().id().toString());
            // Regression for old bug #1: /users/me returned the password hash and TOTP secret.
            Set<String> fields = me.json().properties().stream().map(Map.Entry::getKey).collect(Collectors.toSet());
            assertThat(fields).containsExactlyInAnyOrder(
                    "id", "username", "email", "role", "twoFactorEnabled", "avatarUrl", "createdAt");
        }

        @Test
        void accessTokenIsVerifiableWithThePublishedJwks() throws Exception {
            LoggedIn session = registerAndLogin();
            Response jwks = api.get("/.well-known/jwks.json").send();
            assertThat(jwks.status()).isEqualTo(200);
            assertThat(jwks.text()).doesNotContain("\"d\"").doesNotContain("\"p\""); // no private parts

            // This is exactly what banking-core does: verify locally with the public key, no call to identity.
            SignedJWT jwt = SignedJWT.parse(session.accessToken());
            RSAKey publicKey = JWKSet.parse(jwks.text()).getKeyByKeyId(jwt.getHeader().getKeyID()).toRSAKey();
            assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
            assertThat(jwt.verify(new RSASSAVerifier(publicKey))).isTrue();

            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            assertThat(claims.getSubject()).isEqualTo(session.user().id().toString());
            assertThat(claims.getIssuer()).isEqualTo("finance-tracker-identity");
            assertThat(claims.getAudience()).containsExactly("finance-tracker");
            assertThat(claims.getStringListClaim("roles")).containsExactly("CUSTOMER");
            assertThat(claims.getClaim("mfa_at")).isNotNull();
            assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
                    .isEqualTo(Duration.ofMinutes(15));
        }

        @Test
        void expiredAccessTokenIsRejected() {
            LoggedIn session = registerAndLogin();
            clock.advance(Duration.ofMinutes(16));

            Response me = api.get("/api/users/me").bearer(session.accessToken()).send();
            assertThat(me.status()).isEqualTo(401);
        }

        @Test
        void tokenSignedWithAnotherKeyIsRejected() throws Exception {
            LoggedIn session = registerAndLogin();
            JWTClaimsSet realClaims = SignedJWT.parse(session.accessToken()).getJWTClaimsSet();
            RSAKey attackerKey = new RSAKeyGenerator(2048).keyID(SignedJWT.parse(session.accessToken())
                    .getHeader().getKeyID()).generate();
            SignedJWT forged = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(attackerKey.getKeyID()).build(),
                    new JWTClaimsSet.Builder(realClaims).claim("roles", java.util.List.of("ADMIN")).build());
            forged.sign(new RSASSASigner(attackerKey));

            assertThat(api.get("/api/users/me").bearer(forged.serialize()).send().status()).isEqualTo(401);
        }

        @Test
        void protectedEndpointsNeedAToken() {
            Response response = api.get("/api/users/me").send();
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.headers().getFirst("WWW-Authenticate")).startsWith("Bearer");
        }
    }

    @Nested
    class RefreshTokens {

        @Test
        void refreshRotatesTheToken() {
            LoggedIn session = registerAndLogin();

            Response refreshed = refresh(session.refreshToken());

            assertThat(refreshed.status()).isEqualTo(200);
            assertThat(refreshed.field("accessToken")).isNotBlank();
            String rotated = refreshed.cookie(RefreshCookie.NAME).orElseThrow();
            assertThat(rotated).isNotEqualTo(session.refreshToken());
            assertThat(api.get("/api/users/me").bearer(refreshed.field("accessToken")).send().status()).isEqualTo(200);
        }

        @Test
        void reusingARotatedTokenRevokesTheWholeFamily() {
            LoggedIn session = registerAndLogin();
            String stolenCopy = session.refreshToken();
            String legitimateNext = refresh(session.refreshToken()).cookie(RefreshCookie.NAME).orElseThrow();

            // The attacker (or the user) presents the old token again: theft is detected.
            Response reuse = refresh(stolenCopy);
            assertThat(reuse.status()).isEqualTo(401);
            assertThat(reuse.field("code")).isEqualTo("invalid_session");
            assertThat(reuse.setCookie(RefreshCookie.NAME)).hasValueSatisfying(c -> assertThat(c).contains("Max-Age=0"));

            // Both copies are dead now; everyone must log in again with 2FA.
            assertThat(refresh(legitimateNext).status()).isEqualTo(401);
            assertThat(auditCount(session.user().id(), "TOKEN_REUSE_DETECTED")).isEqualTo(1);
        }

        @Test
        void reuseInOneSessionDoesNotEndOtherSessions() {
            LoggedIn phone = registerAndLogin();
            LoggedIn laptop = login(phone.user(), phone.totpSecret());

            refresh(phone.refreshToken());
            refresh(phone.refreshToken()); // reuse: kills the phone's family only

            assertThat(refresh(laptop.refreshToken()).status()).isEqualTo(200);
        }

        @Test
        void logoutEndsTheSession() {
            LoggedIn session = registerAndLogin();

            Response logout = api.post("/api/auth/logout").cookie(RefreshCookie.NAME, session.refreshToken()).send();

            assertThat(logout.status()).isEqualTo(204);
            assertThat(logout.setCookie(RefreshCookie.NAME)).hasValueSatisfying(c -> assertThat(c).contains("Max-Age=0"));
            assertThat(refresh(session.refreshToken()).status()).isEqualTo(401);
        }

        @Test
        void expiredRefreshTokenIsRejected() {
            LoggedIn session = registerAndLogin();
            clock.advance(Duration.ofDays(15));

            assertThat(refresh(session.refreshToken()).status()).isEqualTo(401);
        }

        @Test
        void missingOrUnknownRefreshTokenIsRejected() {
            assertThat(api.post("/api/auth/refresh").send().status()).isEqualTo(401);
            assertThat(refresh("not-a-real-token").status()).isEqualTo(401);
        }

        @Test
        void lockedUserCannotRefresh() {
            LoggedIn session = registerAndLogin();
            jdbc.sql("UPDATE users SET status = 'LOCKED' WHERE id = :id").param("id", session.user().id()).update();

            assertThat(refresh(session.refreshToken()).status()).isEqualTo(401);
        }

        @Test
        void onlyTheHashOfTheRefreshTokenIsStored() {
            LoggedIn session = registerAndLogin();
            long plain = jdbc.sql("SELECT count(*) FROM refresh_tokens WHERE token_hash = :raw")
                    .param("raw", session.refreshToken()).query(Long.class).single();
            long hashed = jdbc.sql("SELECT count(*) FROM refresh_tokens WHERE token_hash = :hash")
                    .param("hash", SessionService.hash(session.refreshToken())).query(Long.class).single();
            assertThat(plain).isZero();
            assertThat(hashed).isEqualTo(1);
        }

        private Response refresh(String refreshToken) {
            return api.post("/api/auth/refresh").cookie(RefreshCookie.NAME, refreshToken).send();
        }
    }
}
