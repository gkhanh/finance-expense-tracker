package com.financetracker.core.ledger;

import com.financetracker.core.ledger.internal.HistoryCursor;
import com.financetracker.core.ledger.internal.LedgerRepository;
import com.financetracker.core.ledger.internal.LedgerRepository.AccountRow;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The double-entry ledger: the only way money moves in banking-core.
 *
 * <p>Rules it enforces, each backed by the database as well (see {@code V1__core_schema.sql}):
 * <ul>
 *   <li>every entry has at least two legs that sum to zero (deferred trigger at commit);</li>
 *   <li>no wallet goes below zero ({@code CHECK (balance >= 0)});</li>
 *   <li>history is append-only (triggers block UPDATE, DELETE, TRUNCATE);</li>
 *   <li>one entry per business event ({@code UNIQUE (type, reference_id)}).</li>
 * </ul>
 *
 * <p>Writes require the caller's transaction ({@link Propagation#MANDATORY}): the entry must
 * commit together with the business row that caused it (a transfer, a deposit...).
 */
@Service
public class Ledger {

    public static final CurrencyCode CURRENCY = CurrencyCode.VND;

    /**
     * The order in which wallet rows are locked. Every code path locks through
     * {@link #lockWallets}, so all transactions take locks in this one order and two transfers
     * can never wait for each other in a cycle (no deadlock). The UUID's text form sorts the
     * same way as Postgres sorts the uuid type.
     */
    static final Comparator<UUID> LOCK_ORDER = Comparator.comparing(UUID::toString);

    private final LedgerRepository repository;
    private final Clock clock;

    public Ledger(LedgerRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Opens the customer's VND wallet. Safe to call again: returns the existing wallet. */
    @Transactional
    public Wallet openWallet(UUID ownerId) {
        repository.insertWalletIfAbsent(UUID.randomUUID(), ownerId, CURRENCY, now());
        return findWallet(ownerId).orElseThrow();
    }

    @Transactional(readOnly = true)
    public Optional<Wallet> findWallet(UUID ownerId) {
        return repository.findWallet(ownerId, CURRENCY).map(Ledger::wallet);
    }

    @Transactional(readOnly = true)
    public UUID systemAccount(AccountType type) {
        if (type == AccountType.CUSTOMER_WALLET) {
            throw new IllegalArgumentException("Wallets belong to customers");
        }
        return repository.systemAccountId(type, CURRENCY);
    }

    /**
     * Locks the given wallets with {@code SELECT ... FOR UPDATE}, one by one in
     * {@link #LOCK_ORDER}, and returns their current state. The locks are held until the
     * caller's transaction ends. Locking a wallet this transaction already holds is a no-op.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Wallet> lockWallets(Collection<UUID> walletIds) {
        Map<UUID, Wallet> locked = new LinkedHashMap<>();
        for (UUID id : sorted(walletIds)) {
            AccountRow row = repository.lockWallet(id)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown wallet " + id));
            locked.put(id, wallet(row));
        }
        return locked;
    }

    /**
     * Changes a wallet's status under the row lock that every transfer and withdrawal takes: a
     * movement either finishes before the change or sees it. CLOSED is final.
     *
     * @return the status before
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountStatus changeStatus(UUID walletId, AccountStatus status) {
        AccountStatus before = lockWallets(List.of(walletId)).get(walletId).status();
        if (before == AccountStatus.CLOSED && status != AccountStatus.CLOSED) {
            throw new IllegalStateException("Wallet " + walletId + " is closed for good");
        }
        if (before != status) {
            repository.updateWalletStatus(walletId, status);
        }
        return before;
    }

    /**
     * Writes one balanced journal entry and updates the cached wallet balances.
     *
     * @param referenceId the business event (transfer id, ...); posting the same type and
     *                    reference twice throws {@link DuplicateEntryException}
     * @throws InsufficientFundsException if a wallet would go below zero
     * @throws AccountClosedException     if a wallet is closed
     * @throws IllegalArgumentException   if the legs do not balance or name unknown accounts
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PostedEntry post(EntryType type, UUID referenceId, List<Leg> legs) {
        requireBalanced(legs);
        Set<UUID> accountIds = legs.stream().map(Leg::accountId).collect(Collectors.toSet());
        Map<UUID, AccountRow> accounts = repository.findAccounts(accountIds).stream()
                .collect(Collectors.toMap(AccountRow::id, row -> row));
        if (accounts.size() != accountIds.size()) {
            throw new IllegalArgumentException("Entry names unknown accounts: " + accountIds);
        }

        // Lock the wallets (system accounts are never locked: see V1 schema, "hot account").
        List<UUID> walletIds = accounts.values().stream().filter(AccountRow::isWallet).map(AccountRow::id).toList();
        Map<UUID, Money> balances = new LinkedHashMap<>();
        lockWallets(walletIds).forEach((id, wallet) -> {
            if (wallet.status() == AccountStatus.CLOSED) {
                throw new AccountClosedException();
            }
            balances.put(id, wallet.balance());
        });

        Instant now = now();
        UUID entryId = UUID.randomUUID();
        try {
            repository.insertEntry(entryId, type, referenceId, now);
        } catch (DuplicateKeyException e) {
            throw new DuplicateEntryException(type, referenceId);
        }
        for (Leg leg : legs) {
            if (leg.amount().currency() != accounts.get(leg.accountId()).currency()) {
                throw new IllegalArgumentException("Leg currency differs from its account: " + leg);
            }
            Money balanceAfter = null;
            if (balances.containsKey(leg.accountId())) {
                // Wallet = liability: displayed balance = -(sum of postings), so a debit lowers it.
                balanceAfter = balances.get(leg.accountId()).minus(leg.amount());
                if (balanceAfter.isNegative()) {
                    throw new InsufficientFundsException(leg.accountId());
                }
                balances.put(leg.accountId(), balanceAfter);
            }
            repository.insertPosting(UUID.randomUUID(), entryId, leg.accountId(), leg.amount(), balanceAfter,
                    leg.description(), now);
        }
        balances.forEach(repository::updateWalletBalance);
        return new PostedEntry(entryId, now, Map.copyOf(balances));
    }

    /** The wallet's statement, newest first. */
    @Transactional(readOnly = true)
    public StatementPage statement(UUID walletId, String cursor, int limit) {
        HistoryCursor after = cursor == null || cursor.isBlank() ? null : HistoryCursor.decode(cursor);
        // One extra row tells whether another page exists, without a COUNT query.
        List<StatementLine> rows = new ArrayList<>(repository.statement(walletId, after, limit + 1));
        String next = null;
        if (rows.size() > limit) {
            rows = new ArrayList<>(rows.subList(0, limit));
            StatementLine last = rows.getLast();
            next = new HistoryCursor(last.createdAt(), last.id()).encode();
        }
        return new StatementPage(List.copyOf(rows), next);
    }

    @Transactional(readOnly = true)
    public Optional<StatementLine> statementLine(UUID walletId, UUID lineId) {
        return repository.findLine(lineId, walletId);
    }

    /** The movements on a system account in [from, to), oldest first. */
    @Transactional(readOnly = true)
    public List<SystemPosting> systemPostings(AccountType type, Instant from, Instant to) {
        return repository.postingsBetween(systemAccount(type), from, to);
    }

    private static void requireBalanced(List<Leg> legs) {
        if (legs.size() < 2) {
            throw new IllegalArgumentException("A journal entry needs at least two legs");
        }
        Money total = Money.sum(legs.stream().map(Leg::amount).toList(), legs.getFirst().amount().currency());
        if (!total.isZero()) {
            throw new IllegalArgumentException("Legs must sum to zero but sum to " + total);
        }
    }

    private static List<UUID> sorted(Collection<UUID> ids) {
        TreeSet<UUID> set = new TreeSet<>(LOCK_ORDER);
        set.addAll(ids);
        return List.copyOf(set);
    }

    /** Microseconds: what Postgres stores, so cursors built from these times compare exactly. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static Wallet wallet(AccountRow row) {
        return new Wallet(row.id(), row.ownerId(), row.balanceMoney(), row.status());
    }
}
