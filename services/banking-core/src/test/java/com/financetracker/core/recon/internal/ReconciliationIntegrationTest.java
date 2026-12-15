package com.financetracker.core.recon.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.bank.BankClient.BankUnavailableException;
import com.financetracker.core.recon.ReconIssue;
import com.financetracker.core.recon.ReconIssue.Kind;
import com.financetracker.core.recon.ReconIssue.Status;
import com.financetracker.core.recon.ReconRun;
import com.financetracker.core.support.FakeBank;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Real ledger entries against a fake bank statement. The ledger cannot be wiped, so every test
 * gets its own days far in the future, where no other test has booked anything.
 */
class ReconciliationIntegrationTest extends IntegrationTestBase {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final AtomicInteger TEST_NUMBER = new AtomicInteger();

    @Autowired
    ReconciliationService recon;

    @Autowired
    ReconRepository repository;

    private final FakeBank bank = FakeBank.get();
    private LocalDate day;

    @BeforeEach
    void ownDay() {
        day = LocalDate.of(2040, 1, 1).plusDays(30L * TEST_NUMBER.incrementAndGet());
        clock.set(at(12, 0));
    }

    private Instant at(int hour, int minute) {
        return day.atTime(hour, minute).atZone(VIETNAM).toInstant();
    }

    private String accountNumber(TestCustomer customer) {
        return api.get("/api/deposits/account").bearer(customer.token()).send().field("accountNumber");
    }

    /** The bank's webhook for a transfer: what puts the deposit in our ledger. */
    private void depositWebhook(UUID transactionId, String accountNumber, long amount) {
        Response response = bankWebhook(UUID.randomUUID(), "deposit.received", Map.of(
                "transactionId", transactionId.toString(), "accountNumber", accountNumber,
                "amount", amount, "currency", "VND", "senderName", "NGUYEN VAN A"));
        assertThat(response.status()).as(response.toString()).isBetween(200, 299);
    }

    /** A withdrawal that our ledger has as paid out. */
    private UUID paidWithdrawal(TestCustomer customer, long amount) {
        Response response = api.post("/api/withdrawals").bearer(customer.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", amount, "currency", "VND", "beneficiaryAccount", "123456789",
                        "beneficiaryName", "TRAN THI B"))
                .send();
        assertThat(response.status()).as(response.toString()).isBetween(200, 299);
        UUID id = UUID.fromString(response.field("id"));
        Response webhook = bankWebhook(UUID.randomUUID(), "payout.settled", Map.of(
                "payoutId", UUID.randomUUID().toString(), "reference", id.toString(),
                "amount", amount, "currency", "VND"));
        assertThat(webhook.status()).as(webhook.toString()).isBetween(200, 299);
        return id;
    }

    private List<ReconIssue> open() {
        return repository.openOn(day).stream().map(open -> repository.find(open.id()).orElseThrow()).toList();
    }

    @Test
    void equalBooksGiveNoIssuesAndDemoMoneyIsLeftOut() {
        TestCustomer alice = fundedCustomer(1_000_000);
        UUID transaction = UUID.randomUUID();
        bank.credit(transaction, accountNumber(alice), 300_000, clock.instant());
        depositWebhook(transaction, accountNumber(alice), 300_000);
        bank.debit(paidWithdrawal(alice, 100_000), 100_000, clock.instant());

        ReconRun run = recon.run(day);

        assertThat(open()).isEmpty();
        assertThat(run.bankLines()).isEqualTo(2);
        assertThat(run.ledgerEntries()).isEqualTo(2);
        assertThat(run.bankNet()).isEqualTo(200_000);
        assertThat(run.ledgerNet()).isEqualTo(200_000);
    }

    @Test
    void aLostWebhookIsOneIssueHoweverOftenTheDayIsRun() {
        String account = accountNumber(newCustomer());
        bank.credit(UUID.randomUUID(), account, 450_000, clock.instant());

        recon.run(day);
        recon.run(day);

        assertThat(open()).singleElement().satisfies(issue -> {
            assertThat(issue.kind()).isEqualTo(Kind.MISSING_IN_LEDGER);
            assertThat(issue.bankAmount()).isEqualTo(450_000);
            assertThat(issue.ledgerAmount()).isNull();
            assertThat(issue.details()).contains(account);
        });
    }

    @Test
    void moneyBookedDaysLateClosesItsIssueAndOpensNoOther() {
        String account = accountNumber(newCustomer());
        UUID transaction = UUID.randomUUID();
        bank.credit(transaction, account, 450_000, clock.instant());
        recon.run(day);
        UUID issueId = open().getFirst().id();

        clock.advance(Duration.ofDays(3));
        depositWebhook(transaction, account, 450_000);

        assertThat(recon.run(day).differences()).isZero();
        assertThat(recon.run(day.plusDays(3)).differences()).isZero();
        assertThat(repository.find(issueId)).hasValueSatisfying(issue -> {
            assertThat(issue.status()).isEqualTo(Status.RESOLVED);
            assertThat(issue.resolvedBy()).isEqualTo("system");
        });
    }

    @Test
    void anIssueResolvedByAPersonIsNotOpenedAgain() {
        bank.credit(UUID.randomUUID(), accountNumber(newCustomer()), 450_000, clock.instant());
        recon.run(day);
        repository.resolve(open().getFirst().id(), "Returned by the bank", "finance_fay", clock.instant());

        recon.run(day);

        assertThat(open()).isEmpty();
    }

    @Test
    void aPayoutTheBankMadeTwiceIsFound() {
        UUID withdrawal = paidWithdrawal(fundedCustomer(1_000_000), 200_000);
        bank.debit(withdrawal, 200_000, clock.instant());
        FakeBank.StatementLine second = bank.debit(withdrawal, 200_000, clock.instant().plusSeconds(5));

        recon.run(day);

        assertThat(open()).singleElement().satisfies(issue -> {
            assertThat(issue.kind()).isEqualTo(Kind.MISSING_IN_LEDGER);
            assertThat(issue.bankLineId()).isEqualTo(second.id());
            assertThat(issue.bankAmount()).isEqualTo(-200_000);
        });
    }

    @Test
    void aWrongAmountAndAnEntryTheBankDoesNotHaveAreFound() {
        String account = accountNumber(newCustomer());
        UUID wrongAmount = UUID.randomUUID();
        bank.credit(wrongAmount, account, 100_000, clock.instant());
        depositWebhook(wrongAmount, account, 90_000);
        depositWebhook(UUID.randomUUID(), account, 70_000);

        recon.run(day);

        assertThat(open()).extracting(ReconIssue::kind)
                .containsExactlyInAnyOrder(Kind.AMOUNT_MISMATCH, Kind.MISSING_AT_BANK);
    }

    @Test
    void moneyForAnUnknownAccountHasItsOwnKind() {
        UUID transaction = UUID.randomUUID();
        bank.credit(transaction, "970488888888", 60_000, clock.instant());
        depositWebhook(transaction, "970488888888", 60_000);

        recon.run(day);

        assertThat(open()).singleElement()
                .satisfies(issue -> assertThat(issue.kind()).isEqualTo(Kind.UNMATCHED_DEPOSIT));
    }

    @Test
    void aTransferJustBeforeMidnightMatchesItsBookingJustAfter() {
        String account = accountNumber(newCustomer());
        UUID transaction = UUID.randomUUID();
        clock.set(at(23, 59));
        bank.credit(transaction, account, 80_000, clock.instant());
        clock.advance(Duration.ofMinutes(2));
        depositWebhook(transaction, account, 80_000);

        assertThat(recon.run(day).differences()).isZero();
        assertThat(recon.run(day.plusDays(1)).differences()).isZero();
    }

    @Test
    void withoutTheBankNothingIsStored() {
        bank.mode(FakeBank.PayoutMode.ERROR);

        assertThatThrownBy(() -> recon.run(day)).isInstanceOf(BankUnavailableException.class);

        assertThat(repository.findRun(day)).isEmpty();
    }

    @Test
    void theNightlyJobCoversTheLastTwoDays() {
        bank.credit(UUID.randomUUID(), accountNumber(newCustomer()), 10_000, at(10, 0));
        clock.set(day.plusDays(2).atTime(2, 0).atZone(VIETNAM).toInstant());

        new ReconciliationJob(recon).reconcile();

        assertThat(open()).hasSize(1);
        assertThat(repository.findRun(day)).isPresent();
        assertThat(repository.findRun(day.plusDays(1))).isPresent();
    }
}
