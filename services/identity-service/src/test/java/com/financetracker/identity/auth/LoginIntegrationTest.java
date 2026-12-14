package com.financetracker.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import com.financetracker.identity.token.RefreshCookie;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class LoginIntegrationTest extends IntegrationTestBase {

    @Nested
    class PasswordStep {

        @Test
        void firstLoginStartsTotpEnrolment() {
            TestUser user = registerUser();
            JsonNode challenge = startLogin(user);

            assertThat(challenge.path("status").asString()).isEqualTo("MFA_SETUP_REQUIRED");
            assertThat(challenge.path("challengeId").asString()).isNotBlank();
            assertThat(challenge.path("totpSecret").asString()).isNotBlank();
            assertThat(challenge.path("otpauthUrl").asString()).startsWith("otpauth://totp/Finance%20Tracker%3A");
        }

        @Test
        void enrolledUserGetsNoSecretAgain() {
            LoggedIn first = registerAndLogin();
            JsonNode challenge = startLogin(first.user());

            assertThat(challenge.path("status").asString()).isEqualTo("MFA_REQUIRED");
            assertThat(challenge.path("totpSecret").isNull() || challenge.path("totpSecret").isMissingNode()).isTrue();
        }

        @Test
        void wrongPasswordAndUnknownUserGetTheSameAnswer() {
            TestUser user = registerUser();
            Response wrongPassword = api.post("/api/auth/login")
                    .json(Map.of("login", user.username(), "password", "Wr0ng!Password")).send();
            Response unknownUser = api.post("/api/auth/login")
                    .json(Map.of("login", unique("nobody"), "password", "Wr0ng!Password")).send();

            assertThat(wrongPassword.status()).isEqualTo(401);
            assertThat(unknownUser.status()).isEqualTo(401);
            assertThat(wrongPassword.field("code")).isEqualTo("invalid_credentials");
            assertThat(unknownUser.json()).isEqualTo(wrongPassword.json());
            assertThat(auditCount(user.id(), "LOGIN_PASSWORD_FAILED")).isEqualTo(1);
        }

        @Test
        void loginWorksWithEmailInAnyCase() {
            TestUser user = registerUser();
            Response response = api.post("/api/auth/login")
                    .json(Map.of("login", user.email().toUpperCase(), "password", user.password())).send();
            assertThat(response.status()).isEqualTo(200);
        }

        @Test
        void lockedUserCannotLogIn() {
            TestUser user = registerUser();
            jdbc.sql("UPDATE users SET status = 'LOCKED' WHERE id = :id").param("id", user.id()).update();

            Response response = api.post("/api/auth/login")
                    .json(Map.of("login", user.username(), "password", user.password())).send();
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo("invalid_credentials");
        }

        @Test
        void passwordAttemptsAreLimitedPerAccountAcrossIps() {
            TestUser user = registerUser();
            for (int i = 0; i < 10; i++) {
                Response response = api.post("/api/auth/login").fromIp("10.1.0." + (i + 1))
                        .json(Map.of("login", user.username(), "password", "Wr0ng!Password")).send();
                assertThat(response.status()).isEqualTo(401);
            }
            // The 11th attempt is blocked even with the right password, from a new IP.
            Response blocked = api.post("/api/auth/login").fromIp("10.1.0.99")
                    .json(Map.of("login", user.username(), "password", user.password())).send();

            assertThat(blocked.status()).isEqualTo(429);
            assertThat(blocked.field("code")).isEqualTo("rate_limited");
            assertThat(Long.parseLong(blocked.headers().getFirst("Retry-After"))).isBetween(1L, 15 * 60L);
        }
    }

    @Nested
    class TotpStep {

        @Test
        void enrolmentEnablesTotpAndStartsASession() {
            TestUser user = registerUser();
            JsonNode challenge = startLogin(user);
            String code = totp.codeAt(challenge.path("totpSecret").asString(), clock.instant());

            Response session = verify(challenge.path("challengeId").asString(), "TOTP", code);

            assertThat(session.status()).isEqualTo(200);
            assertThat(session.field("accessToken")).isNotBlank();
            assertThat(session.field("tokenType")).isEqualTo("Bearer");
            assertThat(session.json().path("user").path("twoFactorEnabled").asBoolean()).isTrue();
            assertThat(session.headers().getCacheControl()).isEqualTo("no-store");
            assertThat(session.setCookie(RefreshCookie.NAME)).hasValueSatisfying(cookie -> assertThat(cookie)
                    .contains("HttpOnly").contains("Secure").contains("SameSite=Strict").contains("Path=/api/auth"));
            assertThat(auditCount(user.id(), "TOTP_ENABLED")).isEqualTo(1);
        }

        @Test
        void wrongCodeDoesNotEnableTotp() {
            TestUser user = registerUser();
            JsonNode challenge = startLogin(user);
            String wrong = wrongCode(totp.codeAt(challenge.path("totpSecret").asString(), clock.instant()));

            Response response = verify(challenge.path("challengeId").asString(), "TOTP", wrong);

            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo("invalid_code");
            boolean enabled = jdbc.sql("SELECT totp_enabled FROM users WHERE id = :id").param("id", user.id())
                    .query(Boolean.class).single();
            assertThat(enabled).isFalse();
        }

        @Test
        void aChallengeAllowsFiveAttemptsThenDiesEvenForTheRightCode() {
            // Regression for old bug #3: the 2FA step could be brute-forced without limit.
            LoggedIn enrolled = registerAndLogin();
            JsonNode challenge = startLogin(enrolled.user());
            String challengeId = challenge.path("challengeId").asString();
            String right = nextTotpCode(enrolled.totpSecret());

            for (int i = 0; i < 5; i++) {
                assertThat(verify(challengeId, "TOTP", wrongCode(right)).field("code")).isEqualTo("invalid_code");
            }
            Response sixth = verify(challengeId, "TOTP", right);

            assertThat(sixth.status()).isEqualTo(401);
            assertThat(sixth.field("code")).isEqualTo("invalid_challenge");
            assertThat(auditCount(enrolled.user().id(), "MFA_FAILED")).isEqualTo(5);
        }

        @Test
        void aTotpCodeCannotBeReplayed() {
            LoggedIn enrolled = registerAndLogin();
            String usedCode = totp.codeAt(enrolled.totpSecret(), clock.instant());

            // Same 30-second step, new challenge: the code that was just used is refused.
            JsonNode challenge = startLogin(enrolled.user());
            String challengeId = challenge.path("challengeId").asString();
            assertThat(verify(challengeId, "TOTP", usedCode).field("code")).isEqualTo("invalid_code");

            // The next step's code works on the same challenge.
            assertThat(verify(challengeId, "TOTP", nextTotpCode(enrolled.totpSecret())).status()).isEqualTo(200);
        }

        @Test
        void aChallengeExpires() {
            LoggedIn enrolled = registerAndLogin();
            JsonNode challenge = startLogin(enrolled.user());

            clock.advance(Duration.ofMinutes(11));
            Response response = verify(challenge.path("challengeId").asString(), "TOTP",
                    totp.codeAt(enrolled.totpSecret(), clock.instant()));

            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo("invalid_challenge");
        }

        @Test
        void aCompletedChallengeCannotBeUsedAgain() {
            LoggedIn enrolled = registerAndLogin();
            JsonNode challenge = startLogin(enrolled.user());
            String challengeId = challenge.path("challengeId").asString();
            assertThat(verify(challengeId, "TOTP", nextTotpCode(enrolled.totpSecret())).status()).isEqualTo(200);

            Response again = verify(challengeId, "TOTP", nextTotpCode(enrolled.totpSecret()));
            assertThat(again.field("code")).isEqualTo("invalid_challenge");
        }

        @Test
        void anUnknownChallengeIsRejected() {
            Response response = verify("00000000-0000-0000-0000-000000000000", "TOTP", "123456");
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo("invalid_challenge");
        }
    }

    @Nested
    class EmailCode {

        @Test
        void emailedCodeCompletesTheLogin() {
            LoggedIn enrolled = registerAndLogin();
            JsonNode challenge = startLogin(enrolled.user());
            String challengeId = challenge.path("challengeId").asString();

            Response sent = api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId)).send();
            assertThat(sent.status()).isEqualTo(202);

            String code = mailer.lastCodeFor(enrolled.user().email());
            assertThat(verify(challengeId, "EMAIL", code).status()).isEqualTo(200);
        }

        @Test
        void aNewCodeReplacesTheOldOne() {
            LoggedIn enrolled = registerAndLogin();
            String challengeId = startLogin(enrolled.user()).path("challengeId").asString();

            api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId)).send();
            String first = mailer.lastCodeFor(enrolled.user().email());
            api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId)).send();
            String second = mailer.lastCodeFor(enrolled.user().email());
            assumeThat(first).isNotEqualTo(second);

            assertThat(verify(challengeId, "EMAIL", first).field("code")).isEqualTo("invalid_code");
            assertThat(verify(challengeId, "EMAIL", second).status()).isEqualTo(200);
        }

        @Test
        void aCodeOnlyWorksForTheChallengeItWasSentFor() {
            // Regression for old bug #4: codes were looked up by value alone, across all users.
            LoggedIn alice = registerAndLogin();
            LoggedIn bob = registerAndLogin();
            String aliceChallenge = startLogin(alice.user()).path("challengeId").asString();
            String bobChallenge = startLogin(bob.user()).path("challengeId").asString();
            api.post("/api/auth/login/email-code").json(Map.of("challengeId", aliceChallenge)).send();
            api.post("/api/auth/login/email-code").json(Map.of("challengeId", bobChallenge)).send();
            String aliceCode = mailer.lastCodeFor(alice.user().email());
            assumeThat(aliceCode).isNotEqualTo(mailer.lastCodeFor(bob.user().email()));

            Response response = verify(bobChallenge, "EMAIL", aliceCode);
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.field("code")).isEqualTo("invalid_code");
        }

        @Test
        void atMostThreeCodesPerChallenge() {
            LoggedIn enrolled = registerAndLogin();
            String challengeId = startLogin(enrolled.user()).path("challengeId").asString();
            for (int i = 0; i < 3; i++) {
                assertThat(api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId))
                        .send().status()).isEqualTo(202);
            }
            Response fourth = api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId)).send();

            assertThat(fourth.status()).isEqualTo(429);
            assertThat(fourth.field("code")).isEqualTo("too_many_codes");
            assertThat(mailer.sentTo(enrolled.user().email())).hasSize(3);
        }

        @Test
        void parallelVerificationsOfOneCodeCreateExactlyOneSession() throws Exception {
            LoggedIn enrolled = registerAndLogin();
            String challengeId = startLogin(enrolled.user()).path("challengeId").asString();
            api.post("/api/auth/login/email-code").json(Map.of("challengeId", challengeId)).send();
            String code = mailer.lastCodeFor(enrolled.user().email());

            int threads = 6;
            CountDownLatch start = new CountDownLatch(1);
            List<Callable<Integer>> attempts = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                attempts.add(() -> {
                    start.await();
                    return verify(challengeId, "EMAIL", code).status();
                });
            }
            List<Integer> statuses = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
                List<Future<Integer>> futures = attempts.stream().map(pool::submit).toList();
                start.countDown();
                for (Future<Integer> future : futures) {
                    statuses.add(future.get());
                }
            }

            assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 401).hasSize(threads - 1);
            long families = jdbc.sql("SELECT count(DISTINCT family_id) FROM refresh_tokens WHERE user_id = :id")
                    .param("id", enrolled.user().id()).query(Long.class).single();
            assertThat(families).isEqualTo(2); // the enrolment login + exactly one of the parallel ones
        }
    }

    /** A 6-digit code guaranteed to differ from {@code right}. */
    private static String wrongCode(String right) {
        return right.equals("000000") ? "111111" : "000000";
    }
}
