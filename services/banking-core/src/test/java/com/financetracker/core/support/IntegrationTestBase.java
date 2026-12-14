package com.financetracker.core.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.customer.internal.CustomerOnboarding;
import com.financetracker.core.support.TestApi.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Shared setup for banking-core integration tests. Every test creates its own customers with
 * random names, so tests never depend on each other and the (append-only) ledger is never wiped.
 */
@IntegrationTest
public abstract class IntegrationTestBase {

    @LocalServerPort
    private int port;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected CustomerOnboarding onboarding;

    protected TestApi api;

    @DynamicPropertySource
    static void jwks(DynamicPropertyRegistry registry) {
        registry.add("banking.security.jwk-set-uri", TestTokens.get()::jwksUri);
        registry.add("banking.bank.base-url", FakeBank.get()::url);
    }

    /** A customer with a wallet and a valid access token. */
    public record TestCustomer(UUID id, String username, String token) {}

    @BeforeEach
    void resetSharedState() {
        api = new TestApi(port);
        clock.reset();
        FakeBank.get().reset();
    }

    protected static String unique(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    protected static String newKey() {
        return UUID.randomUUID().toString();
    }

    /** Onboards a customer directly (as the UserRegistered consumer would). */
    protected TestCustomer newCustomer() {
        UUID id = UUID.randomUUID();
        String username = unique("user");
        onboarding.onboard(id, username, clock.instant());
        return new TestCustomer(id, username, TestTokens.get().customer(id, username, clock.instant()));
    }

    protected TestCustomer fundedCustomer(long amount) {
        TestCustomer customer = newCustomer();
        topUp(customer, amount);
        return customer;
    }

    protected void topUp(TestCustomer customer, long amount) {
        Response response = api.post("/api/sandbox/top-up")
                .bearer(customer.token())
                .header("Idempotency-Key", newKey())
                .json(Map.of("amount", amount))
                .send();
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
    }

    protected Response transfer(TestCustomer from, String toUsername, long amount, String key) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toUsername", toUsername);
        body.put("amount", amount);
        body.put("currency", "VND");
        return api.post("/api/transfers").bearer(from.token()).header("Idempotency-Key", key).json(body).send();
    }

    protected Response transfer(TestCustomer from, TestCustomer to, long amount) {
        return transfer(from, to.username(), amount, newKey());
    }

    protected long balance(TestCustomer customer) {
        Response response = api.get("/api/accounts/me").bearer(customer.token()).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        return response.json().path("balance").asLong();
    }

    protected UUID walletId(TestCustomer customer) {
        return jdbc.sql("SELECT id FROM accounts WHERE owner_id = :owner")
                .param("owner", customer.id())
                .query(UUID.class)
                .single();
    }

    /**
     * Sends a webhook as the bank would: envelope, X-Bank-Event-Id and an HMAC signature over
     * "timestamp.body" with the shared secret, timestamped with the test clock.
     */
    protected Response bankWebhook(UUID eventId, String type, Map<String, Object> data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("type", type);
        envelope.put("createdAt", clock.instant().toString());
        envelope.put("data", data);
        String body = TestApi.JSON.writeValueAsString(envelope);
        return signedWebhook(body, FakeBank.WEBHOOK_SECRET, clock.instant().getEpochSecond());
    }

    protected Response signedWebhook(String body, String secret, long timestamp) {
        String signature = "t=" + timestamp + ",v1=" + hmac(secret, timestamp + "." + body);
        return api.post("/webhooks/bank").header("X-Bank-Signature", signature).rawJson(body).send();
    }

    protected static String hmac(String secret, String text) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** −(sum of the wallet's postings): what the cached balance must always equal. */
    protected long ledgerBalance(UUID walletId) {
        return jdbc.sql("SELECT -COALESCE(SUM(amount), 0) FROM postings WHERE account_id = :id")
                .param("id", walletId)
                .query(Long.class)
                .single();
    }
}
