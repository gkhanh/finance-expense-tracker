package com.financetracker.identity.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.mfa.TotpService;
import com.financetracker.identity.support.TestApi.Response;
import com.financetracker.identity.token.RefreshCookie;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Shared setup and helpers for integration tests. Each test gets a fresh clock, an empty mailbox
 * and empty rate-limit counters. Users get random names, so tests never depend on each other's
 * data and the database does not need to be wiped.
 */
@IntegrationTest
public abstract class IntegrationTestBase {

    protected static final String PASSWORD = "Str0ng!Passw0rd";

    @LocalServerPort
    private int port;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected RecordingMailer mailer;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected TotpService totp;

    @Autowired
    private StringRedisTemplate redis;

    protected TestApi api;

    public record TestUser(UUID id, String username, String email, String password) {}

    public record LoggedIn(TestUser user, String accessToken, String refreshToken, String totpSecret) {}

    @BeforeEach
    void resetSharedState() {
        api = new TestApi(port);
        clock.reset();
        mailer.clear();
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    protected static String unique(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    protected TestUser registerUser() {
        String username = unique("user");
        String email = username + "@example.com";
        Response response = api.post("/api/auth/register")
                .json(Map.of("username", username, "email", email, "password", PASSWORD))
                .send();
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
        return new TestUser(UUID.fromString(response.field("id")), username, email, PASSWORD);
    }

    /** Password step; returns the challenge. */
    protected JsonNode startLogin(TestUser user) {
        Response response = api.post("/api/auth/login")
                .json(Map.of("login", user.username(), "password", user.password()))
                .send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        return response.json();
    }

    protected Response verify(String challengeId, String method, String code) {
        return api.post("/api/auth/login/verify")
                .json(Map.of("challengeId", challengeId, "method", method, "code", code))
                .send();
    }

    /**
     * The code for the next 30-second TOTP step. Moving the clock first keeps tests clear of the
     * replay protection, which rejects a second code from a step that was already used.
     */
    protected String nextTotpCode(String secret) {
        clock.advance(Duration.ofSeconds(30));
        return totp.codeAt(secret, clock.instant());
    }

    /** Registers a user and completes the first login, including TOTP enrolment. */
    protected LoggedIn registerAndLogin() {
        TestUser user = registerUser();
        JsonNode challenge = startLogin(user);
        assertThat(challenge.path("status").asString()).isEqualTo("MFA_SETUP_REQUIRED");
        String secret = challenge.path("totpSecret").asString();
        Response session = verify(challenge.path("challengeId").asString(), "TOTP",
                totp.codeAt(secret, clock.instant()));
        assertThat(session.status()).as(session.toString()).isEqualTo(200);
        return new LoggedIn(user, session.field("accessToken"),
                session.cookie(RefreshCookie.NAME).orElseThrow(), secret);
    }

    /** A later login of an enrolled user. */
    protected LoggedIn login(TestUser user, String totpSecret) {
        JsonNode challenge = startLogin(user);
        assertThat(challenge.path("status").asString()).isEqualTo("MFA_REQUIRED");
        Response session = verify(challenge.path("challengeId").asString(), "TOTP", nextTotpCode(totpSecret));
        assertThat(session.status()).as(session.toString()).isEqualTo(200);
        return new LoggedIn(user, session.field("accessToken"),
                session.cookie(RefreshCookie.NAME).orElseThrow(), totpSecret);
    }

    protected long auditCount(UUID userId, String event) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE user_id = :id AND event = :event")
                .param("id", userId)
                .param("event", event)
                .query(Long.class)
                .single();
    }
}
