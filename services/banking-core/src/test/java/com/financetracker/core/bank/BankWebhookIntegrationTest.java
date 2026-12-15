package com.financetracker.core.bank;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.FakeBank;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi;
import com.financetracker.core.support.TestApi.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The webhook endpoint itself: who may call it, deduplication, unknown types, failures. */
class BankWebhookIntegrationTest extends IntegrationTestBase {

    private String envelope(UUID eventId, String type, Map<String, Object> data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("type", type);
        envelope.put("data", data);
        return TestApi.JSON.writeValueAsString(envelope);
    }

    private long inboxCount(UUID eventId) {
        return jdbc.sql("SELECT COUNT(*) FROM bank_webhooks WHERE event_id = :id").param("id", eventId)
                .query(Long.class).single();
    }

    @Test
    void thePreviousSecretWorksDuringARotation() {
        UUID id = UUID.randomUUID();
        Response response = signedWebhook(envelope(id, "something.new", Map.of()), "test-webhook-secret-of-last-year",
                clock.instant().getEpochSecond());
        assertThat(response.status()).isEqualTo(200);
    }

    @Test
    void aWebhookWithoutSignatureIsRefused() {
        UUID id = UUID.randomUUID();
        Response response = api.post("/webhooks/bank").rawJson(envelope(id, "something.new", Map.of())).send();

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.field("code")).isEqualTo("invalid_signature");
        assertThat(inboxCount(id)).isZero();
    }

    @Test
    void aWebhookSignedWithAnotherSecretIsRefused() {
        UUID id = UUID.randomUUID();
        Response response = signedWebhook(envelope(id, "something.new", Map.of()), "not-the-secret",
                clock.instant().getEpochSecond());

        assertThat(response.status()).isEqualTo(401);
        assertThat(inboxCount(id)).isZero();
    }

    @Test
    void aTamperedBodyIsRefused() {
        UUID id = UUID.randomUUID();
        String body = envelope(id, "deposit.received", Map.of("amount", 1000));
        long t = clock.instant().getEpochSecond();
        String signature = "t=" + t + ",v1=" + hmac(FakeBank.WEBHOOK_SECRET, t + "." + body);

        Response response = api.post("/webhooks/bank").header("X-Bank-Signature", signature)
                .rawJson(body.replace("1000", "9000000")).send();

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void anOldWebhookIsRefusedEvenWithAValidSignature() {
        UUID id = UUID.randomUUID();
        long sixMinutesAgo = clock.instant().getEpochSecond() - 360;

        Response response = signedWebhook(envelope(id, "something.new", Map.of()), FakeBank.WEBHOOK_SECRET, sixMinutesAgo);

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void anUnknownTypeIsStoredAndAcknowledged() {
        UUID id = UUID.randomUUID();

        Response response = bankWebhook(id, "account.renamed", Map.of("x", 1));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.field("status")).isEqualTo("stored");
        assertThat(inboxCount(id)).isEqualTo(1);
    }

    @Test
    void theSameEventTwiceIsProcessedOnce() {
        UUID id = UUID.randomUUID();

        assertThat(bankWebhook(id, "account.renamed", Map.of()).field("status")).isEqualTo("stored");
        Response again = bankWebhook(id, "account.renamed", Map.of());

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.field("status")).isEqualTo("duplicate");
        assertThat(inboxCount(id)).isEqualTo(1);
    }

    @Test
    void aHandlerFailureIsA500AndLeavesNoTraceSoTheBankRetries() {
        UUID id = UUID.randomUUID();
        // amount 0 breaks the deposits CHECK: the handler throws.
        Map<String, Object> data = Map.of("transactionId", UUID.randomUUID().toString(), "accountNumber", "970400000000",
                "amount", 0, "senderName", "X");

        Response response = bankWebhook(id, "deposit.received", data);

        assertThat(response.status()).isEqualTo(500);
        assertThat(inboxCount(id)).isZero();
    }
}
