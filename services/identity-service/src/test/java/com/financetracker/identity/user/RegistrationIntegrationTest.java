package com.financetracker.identity.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RegistrationIntegrationTest extends IntegrationTestBase {

    private static final Set<String> PUBLIC_USER_FIELDS =
            Set.of("id", "username", "email", "role", "twoFactorEnabled", "avatarUrl", "createdAt");

    @Test
    void registerReturnsOnlyPublicFields() {
        String username = unique("alice");
        Response response = api.post("/api/auth/register")
                .json(Map.of("username", username, "email", username + "@example.com", "password", PASSWORD))
                .send();

        assertThat(response.status()).isEqualTo(201);
        // Regression for old bug #1: the response contained the password hash and TOTP secret.
        assertThat(fieldNames(response.json())).isEqualTo(PUBLIC_USER_FIELDS);
        assertThat(response.text()).doesNotContainIgnoringCase("password").doesNotContainIgnoringCase("secret");
    }

    @Test
    void roleSentByTheClientIsIgnored() {
        // Regression for old bug #2: anyone could register as ADMIN.
        String username = unique("mallory");
        Response response = api.post("/api/auth/register")
                .json(Map.of("username", username, "email", username + "@example.com",
                        "password", PASSWORD, "role", "ADMIN"))
                .send();

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.field("role")).isEqualTo("CUSTOMER");
        String stored = jdbc.sql("SELECT role FROM users WHERE username = :u").param("u", username)
                .query(String.class).single();
        assertThat(stored).isEqualTo("CUSTOMER");
    }

    @Test
    void passwordIsStoredAsBcryptHash() {
        TestUser user = registerUser();
        String hash = jdbc.sql("SELECT password_hash FROM users WHERE id = :id").param("id", user.id())
                .query(String.class).single();
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    void emailAndUsernameAreUniqueIgnoringCase() {
        // Regression for old bug #2: duplicate emails were possible (and "cleaned up" at startup).
        TestUser existing = registerUser();

        Response sameEmail = api.post("/api/auth/register")
                .json(Map.of("username", unique("other"), "email", existing.email().toUpperCase(), "password", PASSWORD))
                .send();
        Response sameUsername = api.post("/api/auth/register")
                .json(Map.of("username", existing.username().toUpperCase(), "email", unique("x") + "@example.com",
                        "password", PASSWORD))
                .send();

        assertThat(sameEmail.status()).isEqualTo(409);
        assertThat(sameEmail.field("code")).isEqualTo("already_registered");
        assertThat(sameUsername.status()).isEqualTo(409);
    }

    @Test
    void concurrentRegistrationsWithTheSameEmailCreateExactlyOneUser() throws Exception {
        String email = unique("race") + "@example.com";
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> attempts = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String username = unique("race" + i);
            String ip = "10.0.1." + (i + 1);
            attempts.add(() -> {
                start.await();
                return api.post("/api/auth/register").fromIp(ip)
                        .json(Map.of("username", username, "email", email, "password", PASSWORD))
                        .send().status();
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

        // The unique index decides; no check-then-insert race.
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        long users = jdbc.sql("SELECT count(*) FROM users WHERE lower(email) = lower(:e)").param("e", email)
                .query(Long.class).single();
        assertThat(users).isEqualTo(1);
    }

    @Test
    void invalidInputReturnsFieldErrors() {
        Response response = api.post("/api/auth/register")
                .json(Map.of("username", "a", "email", "not-an-email", "password", "short"))
                .send();

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.field("code")).isEqualTo("validation_failed");
        assertThat(fieldNames(response.json().path("fields"))).containsExactlyInAnyOrder("username", "email", "password");
    }

    @Test
    void registrationWritesUserRegisteredToTheOutboxInTheSameTransaction() {
        TestUser user = registerUser();

        Map<String, Object> row = jdbc.sql("SELECT topic, event_type, payload FROM outbox WHERE message_key = :key")
                .param("key", user.id().toString())
                .query().singleRow();
        assertThat(row.get("topic")).isEqualTo("identity.events");
        assertThat(row.get("event_type")).isEqualTo("UserRegistered");
        JsonNode envelope = com.financetracker.identity.support.TestApi.JSON.readTree((String) row.get("payload"));
        assertThat(envelope.path("payload").path("userId").asString()).isEqualTo(user.id().toString());
        assertThat(envelope.path("payload").path("username").asString()).isEqualTo(user.username());
        assertThat(envelope.path("eventId").asString()).isNotBlank();
    }

    @Test
    void registrationIsRateLimitedPerIp() {
        String ip = "10.0.2.7";
        for (int i = 0; i < 10; i++) {
            String username = unique("burst");
            assertThat(api.post("/api/auth/register").fromIp(ip)
                    .json(Map.of("username", username, "email", username + "@example.com", "password", PASSWORD))
                    .send().status()).isEqualTo(201);
        }
        String username = unique("burst");
        Response blocked = api.post("/api/auth/register").fromIp(ip)
                .json(Map.of("username", username, "email", username + "@example.com", "password", PASSWORD))
                .send();

        assertThat(blocked.status()).isEqualTo(429);
        assertThat(blocked.headers().getFirst("Retry-After")).isNotBlank();
    }

    private static Set<String> fieldNames(JsonNode node) {
        return node.properties().stream().map(Map.Entry::getKey).collect(Collectors.toSet());
    }
}
