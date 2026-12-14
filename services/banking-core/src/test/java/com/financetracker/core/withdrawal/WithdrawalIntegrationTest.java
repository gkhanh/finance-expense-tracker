package com.financetracker.core.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.FakeBank;
import com.financetracker.core.support.FakeBank.PayoutMode;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import com.financetracker.core.support.TestTokens;
import com.financetracker.core.withdrawal.internal.PayoutDispatcher;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The withdrawal state machine against a fake bank: every row of the failure-case table in
 * docs/design/M3.md. The dispatcher and the stuck check are run by hand.
 */
class WithdrawalIntegrationTest extends IntegrationTestBase {

    private static final long START = 1_000_000;

    @Autowired
    PayoutDispatcher dispatcher;

    private final FakeBank bank = FakeBank.get();

    @BeforeEach
    void parkOtherTestsWithdrawals() {
        // dispatchDue() takes every due withdrawal in the shared database; earlier tests' leftovers
        // must not reach the bank in this test (it would slow down or confuse the counts).
        jdbc.sql("UPDATE withdrawals SET next_attempt_at = '2100-01-01T00:00:00Z' WHERE status = 'REQUESTED'").update();
    }

    private Response withdraw(TestCustomer customer, long amount, String key) {
        return withdraw(customer.token(), amount, key, "123456789");
    }

    private Response withdraw(String token, long amount, String key, String account) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amount);
        body.put("beneficiaryAccount", account);
        body.put("beneficiaryName", "TRAN THI B");
        return api.post("/api/withdrawals").bearer(token).header("Idempotency-Key", key).json(body).send();
    }

    private UUID requested(TestCustomer customer, long amount) {
        Response response = withdraw(customer, amount, newKey());
        assertThat(response.status()).as(response.toString()).isEqualTo(202);
        assertThat(response.field("status")).isEqualTo("REQUESTED");
        return UUID.fromString(response.field("id"));
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM withdrawals WHERE id = :id").param("id", id).query(String.class).single();
    }

    private long entries(UUID withdrawalId, String type) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE reference_id = :id AND type = :type")
                .param("id", withdrawalId).param("type", type).query(Long.class).single();
    }

    /** What this withdrawal left in the in-transit account: 0 once it is final. */
    private long inTransit(UUID withdrawalId) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(p.amount), 0) FROM postings p
                        JOIN journal_entries e ON e.id = p.entry_id
                        JOIN accounts a ON a.id = p.account_id
                        WHERE e.reference_id = :id AND a.type = 'WITHDRAWALS_IN_TRANSIT'
                        """)
                .param("id", withdrawalId).query(Long.class).single();
    }

    private Response payoutWebhook(UUID withdrawalId, String type, String reason) {
        Map<String, Object> data = new LinkedHashMap<>();
        FakeBank.Payout payout = bank.payout(withdrawalId.toString());
        data.put("payoutId", (payout == null ? UUID.randomUUID() : payout.id()).toString());
        data.put("reference", withdrawalId.toString());
        data.put("status", type.equals("payout.settled") ? "SETTLED" : "FAILED");
        data.put("failureReason", reason);
        return bankWebhook(UUID.randomUUID(), type, data);
    }

    @Test
    void aWithdrawalReservesTheMoneyAndCompletesWhenTheBankPays() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 300_000);
        assertThat(balance(alice)).isEqualTo(700_000);
        assertThat(inTransit(id)).isEqualTo(-300_000);   // a credit: we owe it to the bank now

        dispatcher.dispatchDue();
        assertThat(status(id)).isEqualTo("SENT");
        assertThat(bank.payout(id.toString()).request().path("amount").asLong()).isEqualTo(300_000);
        assertThat(bank.payout(id.toString()).request().path("reference").asString()).isEqualTo(id.toString());

        assertThat(payoutWebhook(id, "payout.settled", null).field("status")).isEqualTo("processed");
        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(balance(alice)).isEqualTo(700_000);
        assertThat(inTransit(id)).isZero();
        assertThat(entries(id, "WITHDRAWAL_SETTLED")).isEqualTo(1);
        assertThat(ledgerBalance(walletId(alice))).isEqualTo(700_000);
    }

    @Test
    void timeoutAfterTheBankPaidDoesNotPayTwice() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 200_000);

        bank.mode(PayoutMode.ACCEPT_THEN_TIMEOUT);
        dispatcher.dispatchDue();
        assertThat(status(id)).isEqualTo("REQUESTED");   // no answer: we do not know, so we wait

        bank.mode(PayoutMode.ACCEPT);
        dispatcher.dispatchDue();                          // backoff not over yet: nothing sent
        assertThat(bank.callsFor(id.toString())).isEqualTo(1);

        clock.advance(Duration.ofSeconds(2));
        dispatcher.dispatchDue();                          // retry with the same key

        assertThat(status(id)).isEqualTo("SENT");
        assertThat(bank.callsFor(id.toString())).isEqualTo(2);
        assertThat(bank.payoutsFor(id.toString())).isEqualTo(1);
        assertThat(balance(alice)).isEqualTo(800_000);
    }

    @Test
    void aBankErrorIsRetriedNeverTreatedAsARejection() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 200_000);

        bank.mode(PayoutMode.ERROR);
        dispatcher.dispatchDue();

        assertThat(status(id)).isEqualTo("REQUESTED");
        assertThat(balance(alice)).isEqualTo(800_000);
        assertThat(jdbc.sql("SELECT attempts FROM withdrawals WHERE id = :id").param("id", id)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void bankRejectionReturnsTheFunds() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 400_000);

        bank.mode(PayoutMode.REJECT);
        dispatcher.dispatchDue();

        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(balance(alice)).isEqualTo(START);
        assertThat(inTransit(id)).isZero();
        assertThat(entries(id, "WITHDRAWAL_REVERSED")).isEqualTo(1);
        Response seen = api.get("/api/withdrawals/" + id).bearer(alice.token()).send();
        assertThat(seen.field("failureReason")).contains("Rejected by the bank");
    }

    @Test
    void failedPayoutReturnsTheFunds() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 400_000);
        dispatcher.dispatchDue();
        clock.advance(Duration.ofSeconds(1));   // so the reversal is the newest history line

        payoutWebhook(id, "payout.failed", "Beneficiary account closed");

        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(balance(alice)).isEqualTo(START);
        assertThat(inTransit(id)).isZero();
        Response history = api.get("/api/transactions").bearer(alice.token()).send();
        assertThat(history.json().path("items").get(0).path("description").asString())
                .isEqualTo("Withdrawal returned · Beneficiary account closed");
    }

    @Test
    void aDuplicateFailedWebhookReturnsTheFundsOnce() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 400_000);
        dispatcher.dispatchDue();
        Map<String, Object> data = Map.of("payoutId", bank.payout(id.toString()).id().toString(),
                "reference", id.toString(), "status", "FAILED", "failureReason", "Closed");
        UUID eventId = UUID.randomUUID();

        bankWebhook(eventId, "payout.failed", data);
        Response again = bankWebhook(eventId, "payout.failed", data);

        assertThat(again.field("status")).isEqualTo("duplicate");
        assertThat(balance(alice)).isEqualTo(START);
        assertThat(entries(id, "WITHDRAWAL_REVERSED")).isEqualTo(1);
    }

    @Test
    void settledWebhookBeforeTheBankAnswerIsProcessedCompletesIt() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 250_000);

        // The bank paid and its webhook overtook its answer to our payout call.
        payoutWebhook(id, "payout.settled", null);
        assertThat(status(id)).isEqualTo("COMPLETED");

        dispatcher.dispatchDue();   // nothing due any more; even a late 2xx could not move it back

        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(inTransit(id)).isZero();
        assertThat(entries(id, "WITHDRAWAL_SETTLED")).isEqualTo(1);
    }

    @Test
    void lateContradictingWebhookIsIgnored() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 250_000);
        dispatcher.dispatchDue();
        payoutWebhook(id, "payout.settled", null);

        Response late = payoutWebhook(id, "payout.failed", "Too late");

        assertThat(late.status()).isEqualTo(200);
        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(balance(alice)).isEqualTo(750_000);   // the money was not "returned" a second time
        assertThat(entries(id, "WITHDRAWAL_REVERSED")).isZero();
    }

    @Test
    void stuckWithdrawalIsResolvedByAskingTheBank() {
        TestCustomer alice = fundedCustomer(START);
        UUID id = requested(alice, 100_000);
        dispatcher.dispatchDue();
        bank.settle(bank.payout(id.toString()).id(), "SETTLED", null);   // its webhook got lost

        dispatcher.resolveStuck();
        assertThat(status(id)).isEqualTo("SENT");   // not stuck yet

        clock.advance(Duration.ofMinutes(11));
        dispatcher.resolveStuck();

        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(inTransit(id)).isZero();
    }

    @Test
    void largeWithdrawalNeedsARecentSecondFactor() {
        TestCustomer alice = fundedCustomer(20_000_000);
        String key = newKey();
        Instant now = clock.instant();
        String oldLogin = TestTokens.get().withMfaAt(alice.id(), alice.username(), now, now.minus(Duration.ofMinutes(10)));

        Response refused = withdraw(oldLogin, 15_000_000, key, "123456789");

        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.field("code")).isEqualTo("step_up_required");
        assertThat(balance(alice)).isEqualTo(20_000_000);

        String steppedUp = TestTokens.get().withMfaAt(alice.id(), alice.username(), now, now);
        Response accepted = withdraw(steppedUp, 15_000_000, key, "123456789");   // same key: a retry
        assertThat(accepted.status()).as(accepted.toString()).isEqualTo(202);
        assertThat(balance(alice)).isEqualTo(5_000_000);

        Response small = withdraw(oldLogin, 4_000_000, newKey(), "123456789");
        assertThat(small.status()).as("below the threshold no step-up is needed").isEqualTo(202);
    }

    @Test
    void aWithdrawalCannotOverdrawOrBreakTheLimits() {
        TestCustomer alice = fundedCustomer(100_000);

        Response tooMuch = withdraw(alice, 200_000, newKey());
        Response tooSmall = withdraw(alice, 5_000, newKey());
        Response badAccount = withdraw(alice.token(), 50_000, newKey(), "12-34");

        assertThat(tooMuch.status()).isEqualTo(422);
        assertThat(tooMuch.field("code")).isEqualTo("insufficient_funds");
        assertThat(tooSmall.field("code")).isEqualTo("amount_out_of_range");
        assertThat(badAccount.status()).isEqualTo(400);
        assertThat(balance(alice)).isEqualTo(100_000);
    }

    @Test
    void aRetriedRequestReservesOnce() {
        TestCustomer alice = fundedCustomer(START);
        String key = newKey();

        Response first = withdraw(alice, 100_000, key);
        Response second = withdraw(alice, 100_000, key);

        assertThat(second.field("id")).isEqualTo(first.field("id"));
        assertThat(second.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(balance(alice)).isEqualTo(900_000);
    }

    @Test
    void onlyTheOwnerSeesAWithdrawal() {
        TestCustomer alice = fundedCustomer(START);
        TestCustomer mallory = newCustomer();
        UUID id = requested(alice, 100_000);

        assertThat(api.get("/api/withdrawals/" + id).bearer(mallory.token()).send().status()).isEqualTo(404);
        Response mine = api.get("/api/withdrawals").bearer(alice.token()).send();
        assertThat(mine.json().get(0).path("id").asString()).isEqualTo(id.toString());
    }
}
