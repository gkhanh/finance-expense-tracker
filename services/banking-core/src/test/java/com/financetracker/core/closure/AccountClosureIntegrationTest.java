package com.financetracker.core.closure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.ledger.AccountClosedException;
import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Leg;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import com.financetracker.core.support.TestTokens;
import com.financetracker.money.Money;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class AccountClosureIntegrationTest extends IntegrationTestBase {

    @Autowired
    Ledger ledger;

    @Autowired
    TransactionTemplate transactions;

    private Response close(TestCustomer customer, String key) {
        return api.post("/api/accounts/me/closure").bearer(customer.token()).header("Idempotency-Key", key).send();
    }

    private String status(TestCustomer customer) {
        return jdbc.sql("SELECT status FROM accounts WHERE owner_id = :id").param("id", customer.id())
                .query(String.class).single();
    }

    private long closedEvents(TestCustomer customer) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox WHERE event_type = 'AccountClosed' AND message_key = :id")
                .param("id", customer.id().toString()).query(Long.class).single();
    }

    @Test
    void anEmptyAccountIsClosedOnce() {
        TestCustomer alice = newCustomer();
        String key = newKey();

        Response closed = close(alice, key);

        assertThat(closed.status()).as(closed.toString()).isEqualTo(200);
        assertThat(closed.field("status")).isEqualTo("CLOSED");
        assertThat(status(alice)).isEqualTo("CLOSED");
        assertThat(closedEvents(alice)).isEqualTo(1);
        // The answer got lost: the same request again gets the same answer. A new request does not.
        assertThat(close(alice, key).text()).isEqualTo(closed.text());
        assertThat(close(alice, newKey()).field("code")).isEqualTo("account_closed");
        assertThat(closedEvents(alice)).isEqualTo(1);
    }

    @Test
    void moneyOrAnOpenWithdrawalKeepsItOpen() {
        TestCustomer alice = fundedCustomer(100_000);
        assertThat(close(alice, newKey()).field("code")).isEqualTo("balance_not_zero");

        api.post("/api/withdrawals").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 100_000, "beneficiaryAccount", "123456789", "beneficiaryName", "A")).send();
        assertThat(balance(alice)).isZero();
        assertThat(close(alice, newKey()).field("code")).isEqualTo("withdrawal_in_progress");

        assertThat(status(alice)).isEqualTo("ACTIVE");
        assertThat(closedEvents(alice)).isZero();
    }

    @Test
    void aFrozenAccountCannotBeClosed() {
        TestCustomer alice = newCustomer();
        jdbc.sql("UPDATE accounts SET status = 'FROZEN' WHERE owner_id = :id").param("id", alice.id()).update();

        assertThat(close(alice, newKey()).field("code")).isEqualTo("account_frozen");
    }

    @Test
    void itAlwaysNeedsAFreshSecondFactor() {
        TestCustomer alice = newCustomer();
        String oldFactor = TestTokens.get().withMfaAt(alice.id(), alice.username(), clock.instant(),
                clock.instant().minus(Duration.ofMinutes(6)));

        Response response = close(new TestCustomer(alice.id(), alice.username(), oldFactor), newKey());

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.field("code")).isEqualTo("step_up_required");
        assertThat(status(alice)).isEqualTo("ACTIVE");
    }

    @Test
    void aClosedAccountTakesNoMoneyFromAnywhere() {
        TestCustomer alice = newCustomer();
        TestCustomer bob = fundedCustomer(100_000);
        String account = api.get("/api/deposits/account").bearer(alice.token()).send().field("accountNumber");
        close(alice, newKey());

        assertThat(transfer(bob, alice, 10_000).field("code")).isEqualTo("recipient_unavailable");
        Response topUp = api.post("/api/sandbox/top-up").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 10_000)).send();
        assertThat(topUp.field("code")).isEqualTo("account_closed");
        UUID bankTransaction = UUID.randomUUID();
        Response webhook = bankWebhook(UUID.randomUUID(), "deposit.received", Map.of("transactionId",
                bankTransaction.toString(), "accountNumber", account, "amount", 30_000, "currency", "VND",
                "senderName", "LATE SENDER"));

        // The bank's money is there, so the webhook is accepted and the deposit parked for a person.
        assertThat(webhook.status()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT status FROM deposits WHERE bank_transaction_id = :tx").param("tx", bankTransaction)
                .query(String.class).single()).isEqualTo("UNMATCHED");
        assertThat(ledgerBalance(walletId(alice))).isZero();
    }

    /** The last line of defence: even code that forgets to check cannot book on a closed wallet. */
    @Test
    void theLedgerRefusesAClosedWallet() {
        TestCustomer alice = newCustomer();
        UUID wallet = walletId(alice);
        close(alice, newKey());
        Money amount = Money.vnd(5_000);

        assertThatThrownBy(() -> transactions.executeWithoutResult(tx ->
                ledger.post(EntryType.DEPOSIT, UUID.randomUUID(), List.of(
                        Leg.debit(ledger.systemAccount(AccountType.BANK_SETTLEMENT), amount, "x"),
                        Leg.credit(wallet, amount, "x")))))
                .isInstanceOf(AccountClosedException.class);
    }

    /** A transfer to Alice races her closing: either she has money and stays open, or neither. */
    @Test
    void aRacingTransferNeverLandsOnAClosedAccount() throws Exception {
        TestCustomer bob = fundedCustomer(1_000_000);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 15; i++) {
                TestCustomer alice = newCustomer();
                Future<Response> transfer = pool.submit(() -> transfer(bob, alice, 1_000));
                Future<Response> closing = pool.submit(() -> close(alice, newKey()));

                boolean paid = transfer.get().status() == 201;
                boolean closed = closing.get().status() == 200;

                assertThat(paid).as("paid %s, closed %s", paid, closed).isNotEqualTo(closed);
                assertThat(ledgerBalance(walletId(alice))).isEqualTo(paid ? 1_000 : 0);
            }
        }
    }
}
