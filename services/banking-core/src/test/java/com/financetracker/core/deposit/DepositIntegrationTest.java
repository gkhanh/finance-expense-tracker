package com.financetracker.core.deposit;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.FakeBank;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DepositIntegrationTest extends IntegrationTestBase {

    private String accountNumber(TestCustomer customer) {
        Response response = api.get("/api/deposits/account").bearer(customer.token()).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        return response.field("accountNumber");
    }

    private Response deposit(UUID eventId, UUID bankTransactionId, String accountNumber, long amount) {
        return bankWebhook(eventId, "deposit.received", Map.of("transactionId", bankTransactionId.toString(),
                "accountNumber", accountNumber, "amount", amount, "currency", "VND", "senderName", "NGUYEN VAN A"));
    }

    private String depositStatus(UUID bankTransactionId) {
        return jdbc.sql("SELECT status FROM deposits WHERE bank_transaction_id = :tx").param("tx", bankTransactionId)
                .query(String.class).single();
    }

    @Test
    void eachCustomerKeepsOneAccountNumber() {
        TestCustomer alice = newCustomer();
        TestCustomer bob = newCustomer();

        String first = accountNumber(alice);

        assertThat(accountNumber(alice)).isEqualTo(first);
        assertThat(accountNumber(bob)).isNotEqualTo(first);
    }

    @Test
    void aBankThatIsDownIsA503AndNotOurError() {
        FakeBank.get().mode(FakeBank.PayoutMode.ERROR);

        Response response = api.get("/api/deposits/account").bearer(newCustomer().token()).send();

        assertThat(response.status()).isEqualTo(503);
        assertThat(response.field("code")).isEqualTo("bank_unavailable");
    }

    @Test
    void aBankTransferCreditsTheWallet() {
        TestCustomer alice = newCustomer();
        UUID tx = UUID.randomUUID();

        Response response = deposit(UUID.randomUUID(), tx, accountNumber(alice), 750_000);

        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        assertThat(response.field("status")).isEqualTo("processed");
        assertThat(balance(alice)).isEqualTo(750_000);
        assertThat(ledgerBalance(walletId(alice))).isEqualTo(750_000);
        assertThat(depositStatus(tx)).isEqualTo("COMPLETED");
        Response history = api.get("/api/transactions").bearer(alice.token()).send();
        assertThat(history.json().path("items").get(0).path("description").asString())
                .isEqualTo("From NGUYEN VAN A (bank transfer)");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox WHERE event_type = 'DepositReceived' AND message_key = :k")
                .param("k", alice.id().toString()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aDuplicateWebhookCreditsOnce() {
        TestCustomer alice = newCustomer();
        String number = accountNumber(alice);
        UUID eventId = UUID.randomUUID();
        UUID tx = UUID.randomUUID();

        deposit(eventId, tx, number, 100_000);
        Response again = deposit(eventId, tx, number, 100_000);

        assertThat(again.field("status")).isEqualTo("duplicate");
        assertThat(balance(alice)).isEqualTo(100_000);
    }

    @Test
    void theSameBankTransferUnderANewEventIdCreditsOnce() {
        TestCustomer alice = newCustomer();
        String number = accountNumber(alice);
        UUID tx = UUID.randomUUID();

        deposit(UUID.randomUUID(), tx, number, 100_000);
        Response again = deposit(UUID.randomUUID(), tx, number, 100_000);

        assertThat(again.status()).isEqualTo(200);
        assertThat(balance(alice)).isEqualTo(100_000);
    }

    @Test
    void aTransferToAnUnknownAccountIsParkedWithoutTouchingTheLedger() {
        UUID tx = UUID.randomUUID();
        long entriesBefore = jdbc.sql("SELECT COUNT(*) FROM journal_entries").query(Long.class).single();

        Response response = deposit(UUID.randomUUID(), tx, "970499999999", 50_000);

        assertThat(response.status()).isEqualTo(200);
        assertThat(depositStatus(tx)).isEqualTo("UNMATCHED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM journal_entries").query(Long.class).single()).isEqualTo(entriesBefore);
    }

    @Test
    void theSandboxAsksTheBankToSendATransferIn() {
        TestCustomer alice = newCustomer();
        String number = accountNumber(alice);

        Response response = api.post("/api/sandbox/bank-transfer").bearer(alice.token())
                .json(Map.of("amount", 200_000)).send();

        assertThat(response.status()).as(response.toString()).isEqualTo(202);
        assertThat(FakeBank.get().incomingTransfers())
                .anyMatch(t -> t.accountNumber().equals(number) && t.amount() == 200_000);
        // The wallet changes only when the bank's webhook arrives, as for a real transfer.
        assertThat(balance(alice)).isZero();
    }

    @Test
    void anAccountNumberNeedsAnOnboardedCustomer() {
        TestCustomer ghost = new TestCustomer(UUID.randomUUID(), "ghost", com.financetracker.core.support.TestTokens.get()
                .customer(UUID.randomUUID(), "ghost", clock.instant()));

        Response response = api.get("/api/deposits/account").bearer(ghost.token()).send();

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.field("code")).isEqualTo("account_not_ready");
    }
}
