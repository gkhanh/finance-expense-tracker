package com.financetracker.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import com.financetracker.core.support.TestTokens;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Business rules of P2P transfers, through the HTTP API. */
class TransferIntegrationTest extends IntegrationTestBase {

    @Test
    void transferMovesMoneyAndWritesBothStatementLines() {
        TestCustomer alice = fundedCustomer(1_000_000);
        TestCustomer bob = newCustomer();
        clock.advance(Duration.ofSeconds(1));   // so the transfer is strictly newer than the top-up

        Response response = api.post("/api/transfers").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("toUsername", bob.username(), "amount", 300_000, "currency", "VND", "note", "lunch"))
                .send();

        assertThat(response.status()).as(response.toString()).isEqualTo(201);
        assertThat(response.field("status")).isEqualTo("COMPLETED");
        assertThat(response.json().path("balanceAfter").asLong()).isEqualTo(700_000);
        assertThat(balance(alice)).isEqualTo(700_000);
        assertThat(balance(bob)).isEqualTo(300_000);

        Response bobsLine = api.get("/api/transactions?limit=1").bearer(bob.token()).send();
        assertThat(bobsLine.json().path("items").get(0).path("amount").asLong()).isEqualTo(300_000);
        assertThat(bobsLine.json().path("items").get(0).path("description").asString())
                .isEqualTo("From @" + alice.username() + " · lunch");
        Response alicesLine = api.get("/api/transactions?limit=1").bearer(alice.token()).send();
        assertThat(alicesLine.json().path("items").get(0).path("amount").asLong()).isEqualTo(-300_000);
        assertThat(alicesLine.json().path("items").get(0).path("balanceAfter").asLong()).isEqualTo(700_000);
    }

    @Test
    void insufficientFundsChangesNothing() {
        TestCustomer alice = fundedCustomer(5_000);
        TestCustomer bob = newCustomer();

        Response response = transfer(alice, bob, 5_001);

        assertThat(response.status()).isEqualTo(422);
        assertThat(response.field("code")).isEqualTo("insufficient_funds");
        assertThat(balance(alice)).isEqualTo(5_000);
        assertThat(balance(bob)).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM transfers WHERE sender_id = :id").param("id", alice.id())
                .query(Long.class).single()).isZero();
    }

    @Test
    void exactBalanceCanBeSent() {
        TestCustomer alice = fundedCustomer(5_000);
        TestCustomer bob = newCustomer();
        assertThat(transfer(alice, bob, 5_000).status()).isEqualTo(201);
        assertThat(balance(alice)).isZero();
    }

    @Test
    void unknownRecipientAndSelfTransferAreRejected() {
        TestCustomer alice = fundedCustomer(50_000);
        Response unknown = transfer(alice, "nobody_" + UUID.randomUUID(), 10_000, newKey());
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.field("code")).isEqualTo("recipient_not_found");

        Response self = transfer(alice, alice.username().toUpperCase(), 10_000, newKey());
        assertThat(self.status()).isEqualTo(422);
        assertThat(self.field("code")).isEqualTo("self_transfer");
    }

    @Test
    void amountMustBeWithinTheLimits() {
        TestCustomer alice = fundedCustomer(100_000_000);
        TestCustomer bob = newCustomer();
        assertThat(transfer(alice, bob, 999).field("code")).isEqualTo("amount_out_of_range");
        assertThat(transfer(alice, bob, 50_000_001).field("code")).isEqualTo("amount_out_of_range");
        assertThat(transfer(alice, bob, 1_000).status()).isEqualTo(201);
        assertThat(transfer(alice, bob, 50_000_000).status()).isEqualTo(201);
    }

    @Test
    void dailyLimitResetsAtMidnightVietnamTime() {
        TestCustomer alice = fundedCustomer(100_000_000);
        topUp(alice, 100_000_000);
        TestCustomer bob = newCustomer();
        // 23:00 in Vietnam (UTC+7) = 16:00 UTC.
        clock.set(java.time.Instant.parse("2026-12-14T16:00:00Z"));
        alice = withFreshToken(alice);

        assertThat(transfer(alice, bob, 50_000_000).status()).isEqualTo(201);
        assertThat(transfer(alice, bob, 50_000_000).status()).isEqualTo(201);
        Response third = transfer(alice, bob, 1_000);
        assertThat(third.status()).isEqualTo(422);
        assertThat(third.field("code")).isEqualTo("daily_limit_exceeded");

        clock.advance(Duration.ofHours(1));   // 00:00 in Vietnam: a new day
        alice = withFreshToken(alice);
        assertThat(transfer(alice, bob, 1_000).status()).isEqualTo(201);
    }

    @Test
    void customerWithoutWalletYetGetsAccountNotReady() {
        UUID id = UUID.randomUUID();
        TestCustomer ghost = new TestCustomer(id, "ghost", TestTokens.get().customer(id, "ghost", clock.instant()));
        TestCustomer bob = newCustomer();
        Response response = transfer(ghost, bob, 10_000);
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.field("code")).isEqualTo("account_not_ready");
    }

    @Test
    void invalidRequestsAreRejectedBeforeAnything() {
        TestCustomer alice = fundedCustomer(50_000);
        TestCustomer bob = newCustomer();

        Response noKey = api.post("/api/transfers").bearer(alice.token())
                .json(Map.of("toUsername", bob.username(), "amount", 1_000, "currency", "VND")).send();
        assertThat(noKey.field("code")).isEqualTo("idempotency_key_required");

        Response badKey = transfer(alice, bob.username(), 1_000, "short");
        assertThat(badKey.field("code")).isEqualTo("idempotency_key_invalid");

        Response usd = api.post("/api/transfers").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("toUsername", bob.username(), "amount", 1_000, "currency", "USD")).send();
        assertThat(usd.status()).isEqualTo(400);
        assertThat(usd.json().path("fields").has("currency")).isTrue();

        Response negative = transfer(alice, bob.username(), -5, newKey());
        assertThat(negative.status()).isEqualTo(400);
        assertThat(balance(alice)).isEqualTo(50_000);
    }

    @Test
    void onlyTheTwoPartiesCanSeeATransfer() {
        TestCustomer alice = fundedCustomer(50_000);
        TestCustomer bob = newCustomer();
        TestCustomer eve = newCustomer();
        String id = transfer(alice, bob, 10_000).field("id");

        Response asSender = api.get("/api/transfers/" + id).bearer(alice.token()).send();
        assertThat(asSender.field("direction")).isEqualTo("SENT");
        Response asRecipient = api.get("/api/transfers/" + id).bearer(bob.token()).send();
        assertThat(asRecipient.field("direction")).isEqualTo("RECEIVED");
        assertThat(asRecipient.field("fromUsername")).isEqualTo(alice.username());
        assertThat(api.get("/api/transfers/" + id).bearer(eve.token()).send().status()).isEqualTo(404);
    }

    @Test
    void recipientLookupIsExactAndCaseInsensitive() {
        TestCustomer alice = newCustomer();
        TestCustomer bob = newCustomer();
        Response found = api.get("/api/customers/lookup?username=" + bob.username().toUpperCase()).bearer(alice.token()).send();
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.field("username")).isEqualTo(bob.username());
        assertThat(api.get("/api/customers/lookup?username=user_").bearer(alice.token()).send().status()).isEqualTo(404);
    }

    private TestCustomer withFreshToken(TestCustomer customer) {
        return new TestCustomer(customer.id(), customer.username(),
                TestTokens.get().customer(customer.id(), customer.username(), clock.instant()));
    }
}
