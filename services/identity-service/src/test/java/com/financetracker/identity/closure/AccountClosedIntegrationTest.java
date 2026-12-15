package com.financetracker.identity.closure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.financetracker.identity.avatar.AvatarStore;
import com.financetracker.identity.support.FakeGoogle;
import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import com.financetracker.identity.token.RefreshCookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/** banking-core's AccountClosed, through a real Kafka. */
class AccountClosedIntegrationTest extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    AvatarStore avatars;

    private void accountClosed(UUID eventId, UUID userId) {
        accountClosed(eventId, userId, UUID.randomUUID().toString());
    }

    private void accountClosed(UUID eventId, UUID userId, String correlationId) {
        String value = """
                {"eventId":"%s","eventType":"AccountClosed","occurredAt":"%s",
                 "payload":{"userId":"%s","closedAt":"%s"}}
                """.formatted(eventId, clock.instant(), userId, clock.instant());
        ProducerRecord<String, String> record = new ProducerRecord<>("banking.events", userId.toString(), value);
        record.headers().add("eventId", eventId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventType", "AccountClosed".getBytes(StandardCharsets.UTF_8));
        record.headers().add("correlationId", correlationId.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).join();
    }

    private void close(UUID userId) {
        accountClosed(UUID.randomUUID(), userId);
        await().atMost(WAIT).until(() -> status(userId).equals("CLOSED"));
    }

    private String status(UUID userId) {
        return jdbc.sql("SELECT status FROM users WHERE id = :id").param("id", userId).query(String.class).single();
    }

    private Response register(String username, String email) {
        return api.post("/api/auth/register")
                .json(Map.of("username", username, "email", email, "password", PASSWORD)).send();
    }

    @Test
    void nothingPersonalIsLeftAndNobodyCanSignIn() {
        LoggedIn alice = registerAndLogin();
        avatars.save("0123456789abcdef0123456789abcdef.png", new byte[] {1});
        jdbc.sql("UPDATE users SET avatar_key = '0123456789abcdef0123456789abcdef.png' WHERE id = :id")
                .param("id", alice.user().id()).update();

        close(alice.user().id());

        Map<String, Object> row = jdbc.sql("SELECT * FROM users WHERE id = :id").param("id", alice.user().id())
                .query().singleRow();
        assertThat(row.toString()).doesNotContain(alice.user().username()).doesNotContain(alice.user().email());
        assertThat(row.get("password_hash")).isNull();
        assertThat(row.get("totp_secret_enc")).isNull();
        await().atMost(WAIT).until(() -> avatars.load("0123456789abcdef0123456789abcdef.png").isEmpty());

        assertThat(api.post("/api/auth/refresh").cookie(RefreshCookie.NAME, alice.refreshToken()).send().status())
                .isEqualTo(401);
        Response login = api.post("/api/auth/login")
                .json(Map.of("login", alice.user().username(), "password", PASSWORD)).send();
        assertThat(login.status()).isEqualTo(401);
        assertThat(auditCount(alice.user().id(), "ACCOUNT_CLOSED")).isEqualTo(1);
    }

    @Test
    void theSameEventTwiceTellsTheOthersOnce() {
        UUID userId = registerUser().id();
        UUID eventId = UUID.randomUUID();
        accountClosed(eventId, userId);
        accountClosed(eventId, userId);
        // A third, different event for the same user: same partition, so it is handled last.
        UUID marker = UUID.randomUUID();
        accountClosed(marker, userId);

        await().atMost(WAIT).until(() -> jdbc.sql("SELECT COUNT(*) FROM processed_events WHERE event_id = :id")
                .param("id", marker).query(Long.class).single() == 1);
        assertThat(jdbc.sql("SELECT payload FROM outbox WHERE message_key = :id AND event_type = 'UserClosed'")
                .param("id", userId.toString()).query(String.class).list())
                .singleElement().satisfies(payload -> assertThat(payload).contains("closed_"));
    }

    @Test
    void theNextEventBelongsToTheSameRequest() {
        UUID userId = registerUser().id();
        String requestId = UUID.randomUUID().toString();
        accountClosed(UUID.randomUUID(), userId, requestId);
        await().atMost(WAIT).until(() -> status(userId).equals("CLOSED"));

        assertThat(jdbc.sql("SELECT correlation_id FROM outbox WHERE message_key = :id AND event_type = 'UserClosed'")
                .param("id", userId.toString()).query(String.class).single()).isEqualTo(requestId);
    }

    @Test
    void theEmailIsFreeAgainButTheUsernameIsNot() {
        TestUser alice = registerUser();
        close(alice.id());

        Response sameName = register(alice.username().toUpperCase(), unique("other") + "@example.com");
        assertThat(sameName.status()).isEqualTo(409);
        assertThat(sameName.field("code")).isEqualTo("already_registered");
        assertThat(register(unique("new"), alice.email()).status()).isEqualTo(201);
    }

    @Test
    void theSameGoogleAccountStartsOverAsANewUser() {
        String email = unique("gina") + "@example.com";
        FakeGoogle.Token token = FakeGoogle.token(email);
        assertThat(google(token).status()).isEqualTo(200);
        UUID first = userIdOf(email);
        close(first);

        assertThat(google(token).status()).isEqualTo(200);

        assertThat(userIdOf(email)).isNotEqualTo(first);
    }

    private Response google(FakeGoogle.Token token) {
        return api.post("/api/auth/google").json(Map.of("idToken", token.sign(clock.instant()))).send();
    }

    private UUID userIdOf(String email) {
        return jdbc.sql("SELECT id FROM users WHERE email = :email").param("email", email).query(UUID.class).single();
    }
}
