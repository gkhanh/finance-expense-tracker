package com.financetracker.core.ledger.internal;

import com.financetracker.core.ledger.AccountStatus;
import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.StatementLine;
import com.financetracker.core.ledger.SystemPosting;
import com.financetracker.core.shared.web.Db;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the ledger module. Only {@code com.financetracker.core.ledger} uses it. */
@Repository
public class LedgerRepository {

    private static final String ACCOUNT_COLUMNS = "id, owner_id, type, currency, balance, status";

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code balance} is null for system accounts, which cache no balance. */
    public record AccountRow(UUID id, UUID ownerId, AccountType type, CurrencyCode currency, Long balance,
                             AccountStatus status) {
        public boolean isWallet() {
            return type == AccountType.CUSTOMER_WALLET;
        }

        public Money balanceMoney() {
            return Money.of(balance, currency);
        }
    }

    public List<SystemPosting> postingsBetween(UUID accountId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT e.id, e.type, e.reference_id, p.amount, p.currency, p.created_at
                        FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                        WHERE p.account_id = :account AND p.created_at >= :from AND p.created_at < :to
                        ORDER BY p.created_at, p.id
                        """)
                .param("account", accountId)
                .param("from", Db.ts(from))
                .param("to", Db.ts(to))
                .query((rs, n) -> new SystemPosting(rs.getObject("id", UUID.class),
                        EntryType.valueOf(rs.getString("type")), rs.getObject("reference_id", UUID.class),
                        Money.of(rs.getLong("amount"), CurrencyCode.parse(rs.getString("currency"))),
                        Db.instant(rs, "created_at")))
                .list();
    }

    /** Creates the wallet unless the owner already has one (the unique index decides). */
    public void insertWalletIfAbsent(UUID id, UUID ownerId, CurrencyCode currency, Instant now) {
        jdbc.sql("""
                        INSERT INTO accounts (id, owner_id, type, currency, balance, status, created_at)
                        VALUES (:id, :owner, 'CUSTOMER_WALLET', :currency, 0, 'ACTIVE', :now)
                        ON CONFLICT (owner_id, type, currency) WHERE owner_id IS NOT NULL DO NOTHING
                        """)
                .param("id", id)
                .param("owner", ownerId)
                .param("currency", currency.name())
                .param("now", Db.ts(now))
                .update();
    }

    public Optional<AccountRow> findWallet(UUID ownerId, CurrencyCode currency) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts "
                        + "WHERE owner_id = :owner AND type = 'CUSTOMER_WALLET' AND currency = :currency")
                .param("owner", ownerId)
                .param("currency", currency.name())
                .query(LedgerRepository::account)
                .optional();
    }

    public UUID systemAccountId(AccountType type, CurrencyCode currency) {
        return jdbc.sql("SELECT id FROM accounts WHERE type = :type AND currency = :currency AND owner_id IS NULL")
                .param("type", type.name())
                .param("currency", currency.name())
                .query(UUID.class)
                .single();
    }

    public List<AccountRow> findAccounts(Collection<UUID> ids) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id IN (:ids)")
                .param("ids", ids)
                .query(LedgerRepository::account)
                .list();
    }

    /**
     * Locks one wallet row until the transaction ends and returns its current balance. A
     * concurrent transaction asking for the same row waits here; when it gets the lock, it reads
     * the balance the first transaction committed (READ COMMITTED re-reads a locked row).
     */
    public Optional<AccountRow> lockWallet(UUID id) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts "
                        + "WHERE id = :id AND type = 'CUSTOMER_WALLET' FOR UPDATE")
                .param("id", id)
                .query(LedgerRepository::account)
                .optional();
    }

    public void insertEntry(UUID id, EntryType type, UUID referenceId, Instant now) {
        jdbc.sql("INSERT INTO journal_entries (id, type, reference_id, created_at) VALUES (:id, :type, :ref, :now)")
                .param("id", id)
                .param("type", type.name())
                .param("ref", referenceId)
                .param("now", Db.ts(now))
                .update();
    }

    public void insertPosting(UUID id, UUID entryId, UUID accountId, Money amount, Money balanceAfter,
                              String description, Instant now) {
        jdbc.sql("""
                        INSERT INTO postings (id, entry_id, account_id, amount, currency, balance_after, description, created_at)
                        VALUES (:id, :entry, :account, :amount, :currency, :balanceAfter, :description, :now)
                        """)
                .param("id", id)
                .param("entry", entryId)
                .param("account", accountId)
                .param("amount", amount.amount())
                .param("currency", amount.currency().name())
                .param("balanceAfter", balanceAfter == null ? null : balanceAfter.amount())
                .param("description", description)
                .param("now", Db.ts(now))
                .update();
    }

    public void updateWalletBalance(UUID id, Money balance) {
        jdbc.sql("UPDATE accounts SET balance = :balance, version = version + 1 WHERE id = :id")
                .param("balance", balance.amount())
                .param("id", id)
                .update();
    }

    public void updateWalletStatus(UUID id, AccountStatus status) {
        jdbc.sql("UPDATE accounts SET status = :status, version = version + 1 WHERE id = :id")
                .param("status", status.name())
                .param("id", id)
                .update();
    }

    private static final String LINE_SELECT = """
            SELECT p.id, p.entry_id, e.type, e.reference_id, p.amount, p.currency, p.balance_after,
                   p.description, p.created_at
            FROM postings p JOIN journal_entries e ON e.id = p.entry_id
            """;

    /** Newest first; {@code after} = the last line of the previous page, or null for the first page. */
    public List<StatementLine> statement(UUID accountId, HistoryCursor after, int limit) {
        String where = after == null
                ? "WHERE p.account_id = :account "
                : "WHERE p.account_id = :account AND (p.created_at, p.id) < (:cursorTime, :cursorId) ";
        JdbcClient.StatementSpec spec = jdbc.sql(LINE_SELECT + where
                        + "ORDER BY p.created_at DESC, p.id DESC LIMIT :limit")
                .param("account", accountId)
                .param("limit", limit);
        if (after != null) {
            spec = spec.param("cursorTime", Db.ts(after.createdAt())).param("cursorId", after.id());
        }
        return spec.query(LedgerRepository::line).list();
    }

    public Optional<StatementLine> findLine(UUID postingId, UUID accountId) {
        return jdbc.sql(LINE_SELECT + "WHERE p.id = :id AND p.account_id = :account")
                .param("id", postingId)
                .param("account", accountId)
                .query(LedgerRepository::line)
                .optional();
    }

    private static AccountRow account(ResultSet rs, int row) throws SQLException {
        return new AccountRow(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_id", UUID.class),
                AccountType.valueOf(rs.getString("type")),
                CurrencyCode.parse(rs.getString("currency")),
                Db.nullableLong(rs, "balance"),
                AccountStatus.valueOf(rs.getString("status")));
    }

    /** Postings are signed from the bank's view; a statement shows the customer's view (negated). */
    private static StatementLine line(ResultSet rs, int row) throws SQLException {
        CurrencyCode currency = CurrencyCode.parse(rs.getString("currency"));
        Long balanceAfter = Db.nullableLong(rs, "balance_after");
        return new StatementLine(
                rs.getObject("id", UUID.class),
                rs.getObject("entry_id", UUID.class),
                EntryType.valueOf(rs.getString("type")),
                rs.getObject("reference_id", UUID.class),
                Money.of(rs.getLong("amount"), currency).negate(),
                balanceAfter == null ? null : Money.of(balanceAfter, currency),
                rs.getString("description"),
                Db.instant(rs, "created_at"));
    }
}
