package com.financetracker.identity.auth.google;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.FakeGoogle;
import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class GoogleLoginIntegrationTest extends IntegrationTestBase {

    @Nested
    class TokenValidation {

        // Regressions for old bug #5: the token's audience and email_verified were not checked.

        @Test
        void tokenForAnotherAppIsRejected() {
            String token = FakeGoogle.token(newEmail()).audience("some-other-app.apps.googleusercontent.com")
                    .sign(clock.instant());
            assertRejected(google(token), "invalid_google_token");
        }

        @Test
        void unverifiedEmailIsRejected() {
            String token = FakeGoogle.token(newEmail()).emailVerified(false).sign(clock.instant());
            assertRejected(google(token), "google_email_unverified");
        }

        @Test
        void tokenFromAnotherIssuerIsRejected() {
            String token = FakeGoogle.token(newEmail()).issuer("https://evil.example.com").sign(clock.instant());
            assertRejected(google(token), "invalid_google_token");
        }

        @Test
        void expiredTokenIsRejected() {
            String token = FakeGoogle.token(newEmail()).issuedAt(clock.instant().minus(Duration.ofHours(2)))
                    .sign(clock.instant());
            assertRejected(google(token), "invalid_google_token");
        }

        @Test
        void tokenSignedByAnotherKeyIsRejected() {
            String token = FakeGoogle.token(newEmail()).signedWith(FakeGoogle.generate()).sign(clock.instant());
            assertRejected(google(token), "invalid_google_token");
        }

        @Test
        void garbageIsRejected() {
            assertRejected(google("not.a.jwt"), "invalid_google_token");
        }

        private void assertRejected(Response response, String code) {
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo(code);
        }
    }

    @Test
    void firstGoogleLoginCreatesAUserAndStillRequires2fa() {
        String email = newEmail();
        Response response = google(FakeGoogle.token(email).sign(clock.instant()));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.field("status")).isEqualTo("MFA_SETUP_REQUIRED");
        assertThat(response.json().has("accessToken")).isFalse(); // no session before the second factor
        Map<String, Object> user = jdbc.sql("SELECT username, password_hash, role FROM users WHERE email = :e")
                .param("e", email).query().singleRow();
        assertThat(user.get("password_hash")).isNull();
        assertThat(user.get("role")).isEqualTo("CUSTOMER");
        assertThat((String) user.get("username")).startsWith(email.substring(0, email.indexOf('@')));
    }

    @Test
    void returningGoogleUserGetsTheSameAccountAndTheTotpChallenge() {
        String email = newEmail();
        FakeGoogle.Token token = FakeGoogle.token(email);
        JsonNode first = google(token.sign(clock.instant())).json();
        Response session = verify(first.path("challengeId").asString(), "TOTP",
                totp.codeAt(first.path("totpSecret").asString(), clock.instant()));
        assertThat(session.status()).isEqualTo(200);
        String userId = session.json().path("user").path("id").asString();

        clock.advance(Duration.ofMinutes(1));
        Response second = google(token.sign(clock.instant()));

        assertThat(second.field("status")).isEqualTo("MFA_REQUIRED");
        long users = jdbc.sql("SELECT count(*) FROM users WHERE lower(email) = lower(:e)").param("e", email)
                .query(Long.class).single();
        assertThat(users).isEqualTo(1);
        long links = jdbc.sql("SELECT count(*) FROM oauth_identities WHERE subject = :s AND user_id = :u")
                .param("s", token.subject()).param("u", java.util.UUID.fromString(userId)).query(Long.class).single();
        assertThat(links).isEqualTo(1);
    }

    @Test
    void existingPasswordAccountIsNotLinkedAutomatically() {
        // Protects against pre-account hijacking: someone registered this email with their own password.
        TestUser existing = registerUser();
        Response response = google(FakeGoogle.token(existing.email()).sign(clock.instant()));

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.field("code")).isEqualTo("account_exists");
        long links = jdbc.sql("SELECT count(*) FROM oauth_identities WHERE user_id = :u")
                .param("u", existing.id()).query(Long.class).single();
        assertThat(links).isZero();
    }

    @Test
    void googleOnlyUserCannotLogInWithAnEmptyPassword() {
        String email = newEmail();
        google(FakeGoogle.token(email).sign(clock.instant()));
        String username = jdbc.sql("SELECT username FROM users WHERE email = :e").param("e", email)
                .query(String.class).single();

        Response response = api.post("/api/auth/login").json(Map.of("login", username, "password", "anything")).send();
        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void usernameCollisionsGetASuffix() {
        TestUser existing = registerUser();
        String email = existing.username() + "@gmail.example";

        google(FakeGoogle.token(email).sign(clock.instant()));

        String username = jdbc.sql("SELECT username FROM users WHERE email = :e").param("e", email)
                .query(String.class).single();
        assertThat(username).startsWith(existing.username() + "_").isNotEqualTo(existing.username());
    }

    private Response google(String idToken) {
        return api.post("/api/auth/google").json(Map.of("idToken", idToken)).send();
    }

    private static String newEmail() {
        return unique("g") + "@gmail.example";
    }
}
