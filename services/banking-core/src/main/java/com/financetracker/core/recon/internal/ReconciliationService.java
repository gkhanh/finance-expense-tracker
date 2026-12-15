package com.financetracker.core.recon.internal;

import com.financetracker.core.bank.BankClient;
import com.financetracker.core.deposit.Deposits;
import com.financetracker.core.deposit.Deposits.Deposit;
import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.SystemPosting;
import com.financetracker.core.recon.ReconIssue.Kind;
import com.financetracker.core.recon.ReconRun;
import com.financetracker.core.recon.internal.ReconRepository.Finding;
import com.financetracker.core.recon.internal.StatementMatcher.Difference;
import com.financetracker.core.recon.internal.StatementMatcher.Movement;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Compares one day of the bank's statement with our BANK_SETTLEMENT account (docs/design/M4.md).
 *
 * <p>The two books are written by different systems, so agreeing is strong evidence that both
 * are right. Differences become issues for a person; nothing is corrected automatically, because
 * the code that would do it is the code that may have the bug.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    static final String SYSTEM = "system";
    private static final int MAX_DETAILS = 300;

    /**
     * How many days late we may book a bank movement and still recognise it. Without the look
     * back, a booking three days late would be reported as "missing at the bank" on its own day.
     */
    private static final int LOOK_BACK_DAYS = 7;

    private final BankClient bank;
    private final Ledger ledger;
    private final Deposits deposits;
    private final ReconRepository repository;
    private final TransactionTemplate transactions;
    private final boolean sandbox;
    private final ZoneId zone;
    private final Clock clock;

    public ReconciliationService(BankClient bank, Ledger ledger, Deposits deposits, ReconRepository repository,
                                 TransactionTemplate transactions, CoreProperties properties, Clock clock) {
        this.bank = bank;
        this.ledger = ledger;
        this.deposits = deposits;
        this.repository = repository;
        this.transactions = transactions;
        this.sandbox = properties.sandbox().enabled();
        this.zone = properties.limits().zone();
        this.clock = clock;
    }

    /**
     * Safe to repeat: known issues are not added again, and open issues that match by now (the
     * webhook was only late) are closed.
     *
     * @throws BankClient.BankUnavailableException if the bank does not answer; nothing is stored
     */
    public ReconRun run(LocalDate day) {
        Instant from = startOf(day);
        Instant to = startOf(day.plusDays(1));
        Instant lookFrom = startOf(day.minusDays(LOOK_BACK_DAYS));
        // Outside the transaction: a slow bank must not hold a database connection.
        List<Movement> bankSide = bank.statement(lookFrom, startOf(day.plusDays(2))).stream()
                .map(ReconciliationService::fromBank)
                .toList();
        return transactions.execute(tx -> compareAndStore(day, from, to, lookFrom, bankSide));
    }

    private ReconRun compareAndStore(LocalDate day, Instant from, Instant to, Instant lookFrom, List<Movement> bankSide) {
        Instant now = clock.instant();
        // Our side up to now, so running an old day again finds what was booked late.
        Instant lookTo = now.isAfter(to) ? now.plusSeconds(1) : to;
        List<Deposit> recorded = deposits.recordedBetween(lookFrom, lookTo);
        Map<UUID, Deposit> depositsById = recorded.stream().collect(Collectors.toMap(Deposit::id, Function.identity()));
        Set<String> parked = recorded.stream().filter(deposit -> !deposit.matched())
                .map(deposit -> depositKey(deposit.bankTransactionId()))
                .collect(Collectors.toSet());
        List<Movement> ledgerSide = ledger.systemPostings(AccountType.BANK_SETTLEMENT, lookFrom, lookTo).stream()
                // Demo money never touched the bank. With the sandbox off it must not exist.
                .filter(posting -> !(sandbox && posting.type() == EntryType.SANDBOX_TOP_UP))
                .map(posting -> fromLedger(posting, depositsById))
                .toList();

        List<Finding> found = StatementMatcher.compare(bankSide, ledgerSide).stream()
                .filter(difference -> within(difference.about().at(), from, to))
                .map(difference -> finding(difference, day, parked))
                .toList();
        found.forEach(finding -> repository.insertIfNew(finding, now));
        Set<String> foundKeys = found.stream().map(Finding::key).collect(Collectors.toSet());
        repository.openOn(day).stream()
                .filter(issue -> !foundKeys.contains(issue.key()))
                .forEach(issue -> repository.resolve(issue.id(), "Both sides agree now", SYSTEM, now));

        List<Movement> bankDay = bankSide.stream().filter(m -> within(m.at(), from, to)).toList();
        List<Movement> ledgerDay = ledgerSide.stream().filter(m -> within(m.at(), from, to)).toList();
        ReconRun run = new ReconRun(day, bankDay.size(), ledgerDay.size(), net(bankDay), net(ledgerDay),
                found.size(), now);
        repository.saveRun(run);
        if (found.isEmpty()) {
            log.info("Reconciliation of {}: {} bank lines, no differences", day, bankDay.size());
        } else {
            log.error("Reconciliation of {}: {} differences, {} bank lines", day, found.size(), bankDay.size());
        }
        return run;
    }

    /** Today in the bank's time zone. */
    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone).toInstant();
    }

    private static Movement fromBank(BankClient.StatementLine line) {
        Money amount = Money.of(line.amount(), CurrencyCode.parse(line.currency()));
        if (line.direction().equals("CREDIT")) {
            // Deposit lines from before M4 have no transaction id: keyed by themselves, they match nothing.
            String key = line.transactionId() == null ? "line:" + line.id() : depositKey(line.transactionId());
            return new Movement(line.id(), key, amount, line.createdAt(),
                    "Transfer from " + line.counterparty() + " to account " + line.reference());
        }
        return new Movement(line.id(), payoutKey(line.reference()), amount.negate(), line.createdAt(),
                "Payout to " + line.counterparty() + ", withdrawal " + line.reference());
    }

    private static Movement fromLedger(SystemPosting posting, Map<UUID, Deposit> deposits) {
        String key = switch (posting.type()) {
            case DEPOSIT -> {
                Deposit deposit = deposits.get(posting.referenceId());
                yield deposit == null ? "entry:" + posting.entryId() : depositKey(deposit.bankTransactionId());
            }
            case WITHDRAWAL_SETTLED -> payoutKey(posting.referenceId().toString());
            default -> "entry:" + posting.entryId();
        };
        return new Movement(posting.entryId(), key, posting.amount(), posting.createdAt(),
                posting.type() + " " + posting.referenceId());
    }

    private static Finding finding(Difference difference, LocalDate day, Set<String> parkedDeposits) {
        Movement line = difference.bank();
        Movement entry = difference.ledger();
        Movement about = difference.about();
        Kind kind;
        if (line == null) {
            kind = Kind.MISSING_AT_BANK;
        } else if (entry != null) {
            kind = Kind.AMOUNT_MISMATCH;
        } else if (parkedDeposits.contains(line.key())) {
            kind = Kind.UNMATCHED_DEPOSIT;
        } else {
            kind = Kind.MISSING_IN_LEDGER;
        }
        String details = about.details();
        return new Finding(kind + ":" + about.id(), day, kind,
                line == null ? null : line.id(), entry == null ? null : entry.id(),
                line == null ? null : line.amount().amount(), entry == null ? null : entry.amount().amount(),
                about.amount().currency().name(),
                details.length() > MAX_DETAILS ? details.substring(0, MAX_DETAILS) : details, about.at());
    }

    private static String depositKey(UUID bankTransactionId) {
        return "deposit:" + bankTransactionId;
    }

    private static String payoutKey(String withdrawalId) {
        return "payout:" + withdrawalId;
    }

    private static boolean within(Instant at, Instant from, Instant to) {
        return !at.isBefore(from) && at.isBefore(to);
    }

    private static long net(List<Movement> movements) {
        return Money.sum(movements.stream().map(Movement::amount).toList(), Ledger.CURRENCY).amount();
    }
}
