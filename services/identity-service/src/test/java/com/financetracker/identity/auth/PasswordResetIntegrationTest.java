package com.financetracker.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import com.financetracker.identity.token.RefreshCookie;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PasswordResetIntegrationTest extends IntegrationTestBase {

    private static final String NEW_PASSWORD = "N3w!Password99";

    @Test
    void resetWithTheEmailedCodeChangesThePasswordAndEndsAllSessions() {
        LoggedIn session = registerAndLogin();
        String challengeId = forgot(session.user().email()).field("challengeId");
        String code = mailer.lastCodeFor(session.user().email());

        Response reset = reset(challengeId, code, NEW_PASSWORD);

        assertThat(reset.status()).isEqualTo(200);
        assertThat(api.post("/api/auth/refresh").cookie(RefreshCookie.NAME, session.refreshToken()).send().status())
                .isEqualTo(401);
        assertThat(login(session.user().username(), session.user().password()).status()).isEqualTo(401);
        assertThat(login(session.user().username(), NEW_PASSWORD).status()).isEqualTo(200);
        assertThat(mailer.sentTo(session.user().email()).getLast().subject()).contains("password was changed");
        assertThat(auditCount(session.user().id(), "PASSWORD_RESET")).isEqualTo(1);
    }

    @Test
    void unknownEmailGetsTheSameAnswer() {
        // Regression for old bug #4: the response told whether the email was registered.
        TestUser user = registerUser();
        Response known = forgot(user.email());
        Response unknown = forgot(unique("nobody") + "@example.com");

        assertThat(unknown.status()).isEqualTo(known.status()).isEqualTo(202);
        assertThat(unknown.field("message")).isEqualTo(known.field("message"));
        assertThat(unknown.field("challengeId")).matches("[0-9a-f-]{36}");
    }

    @Test
    void resetAgainstAFakeChallengeFailsLikeAWrongCode() {
        TestUser user = registerUser();
        String realChallenge = forgot(user.email()).field("challengeId");
        String fakeChallenge = forgot(unique("nobody") + "@example.com").field("challengeId");
        String wrong = wrongCode(mailer.lastCodeFor(user.email()));

        Response onReal = reset(realChallenge, wrong, NEW_PASSWORD);
        Response onFake = reset(fakeChallenge, wrong, NEW_PASSWORD);

        assertThat(onReal.status()).isEqualTo(400);
        assertThat(onFake.json()).isEqualTo(onReal.json());
    }

    @Test
    void aChallengeAllowsFiveAttempts() {
        // Regression for old bug #4: the 6-digit code could be brute-forced without limit.
        TestUser user = registerUser();
        String challengeId = forgot(user.email()).field("challengeId");
        String right = mailer.lastCodeFor(user.email());

        for (int i = 0; i < 5; i++) {
            assertThat(reset(challengeId, wrongCode(right), NEW_PASSWORD).status()).isEqualTo(400);
        }
        assertThat(reset(challengeId, right, NEW_PASSWORD).field("code")).isEqualTo("invalid_reset_code");
        assertThat(login(user.username(), user.password()).status()).isEqualTo(200);
    }

    @Test
    void aCodeOnlyWorksForItsOwnChallenge() {
        TestUser alice = registerUser();
        TestUser bob = registerUser();
        forgot(alice.email());
        String bobChallenge = forgot(bob.email()).field("challengeId");
        String aliceCode = mailer.lastCodeFor(alice.email());
        assumeThat(aliceCode).isNotEqualTo(mailer.lastCodeFor(bob.email()));

        assertThat(reset(bobChallenge, aliceCode, NEW_PASSWORD).status()).isEqualTo(400);
    }

    @Test
    void aCodeWorksOnceAndExpires() {
        TestUser user = registerUser();
        String challengeId = forgot(user.email()).field("challengeId");
        String code = mailer.lastCodeFor(user.email());
        assertThat(reset(challengeId, code, NEW_PASSWORD).status()).isEqualTo(200);
        assertThat(reset(challengeId, code, "An0ther!Password").status()).isEqualTo(400);

        String second = forgot(user.email()).field("challengeId");
        String secondCode = mailer.lastCodeFor(user.email());
        clock.advance(Duration.ofMinutes(16));
        assertThat(reset(second, secondCode, "An0ther!Password").status()).isEqualTo(400);
    }

    @Test
    void forgotIsLimitedPerEmail() {
        TestUser user = registerUser();
        for (int i = 0; i < 3; i++) {
            assertThat(api.post("/api/auth/password/forgot").fromIp("10.2.0." + (i + 1))
                    .json(Map.of("email", user.email())).send().status()).isEqualTo(202);
        }
        Response fourth = api.post("/api/auth/password/forgot").fromIp("10.2.0.9")
                .json(Map.of("email", user.email())).send();

        assertThat(fourth.status()).isEqualTo(429);
        assertThat(mailer.sentTo(user.email())).hasSize(3);
    }

    @Test
    void newPasswordMustFollowThePolicy() {
        TestUser user = registerUser();
        String challengeId = forgot(user.email()).field("challengeId");

        Response response = reset(challengeId, mailer.lastCodeFor(user.email()), "weak");
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.field("code")).isEqualTo("validation_failed");
    }

    private Response forgot(String email) {
        return api.post("/api/auth/password/forgot").json(Map.of("email", email)).send();
    }

    private Response reset(String challengeId, String code, String newPassword) {
        return api.post("/api/auth/password/reset")
                .json(Map.of("challengeId", challengeId, "code", code, "newPassword", newPassword)).send();
    }

    private Response login(String login, String password) {
        return api.post("/api/auth/login").json(Map.of("login", login, "password", password)).send();
    }

    private static String wrongCode(String right) {
        return right.equals("000000") ? "111111" : "000000";
    }
}
