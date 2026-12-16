package com.financetracker.core.expense.internal;

import com.financetracker.core.expense.Expense;
import com.financetracker.core.shared.web.Db;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every statement names the owner: there is no way to reach a record by its id alone. */
@Repository
public class ExpenseRepository {

    private static final String COLUMNS = "id, amount, currency, category, description, spent_on";

    private final JdbcClient jdbc;

    public ExpenseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, Expense expense, Instant now) {
        jdbc.sql("""
                        INSERT INTO expenses (id, user_id, amount, currency, category, description, spent_on, created_at)
                        VALUES (:id, :userId, :amount, :currency, :category, :description, :day, :now)
                        """)
                .param("id", expense.id())
                .param("userId", userId)
                .param("amount", expense.amount().amount())
                .param("currency", expense.amount().currency().name())
                .param("category", expense.category())
                .param("description", expense.description())
                .param("day", expense.date())
                .param("now", Db.ts(now))
                .update();
    }

    /** @return false if this customer has no such record */
    public boolean update(UUID userId, Expense expense) {
        return jdbc.sql("""
                        UPDATE expenses SET amount = :amount, currency = :currency, category = :category, description = :description, spent_on = :day
                        WHERE id = :id AND user_id = :userId
                        """)
                .param("id", expense.id())
                .param("userId", userId)
                .param("amount", expense.amount().amount())
                .param("currency", expense.amount().currency().name())
                .param("category", expense.category())
                .param("description", expense.description())
                .param("day", expense.date())
                .update() == 1;
    }

    /** @return false if this customer has no such record */
    public boolean delete(UUID userId, UUID id) {
        return jdbc.sql("DELETE FROM expenses WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .update() == 1;
    }

    public void deleteAll(UUID userId) {
        jdbc.sql("DELETE FROM expenses WHERE user_id = :userId").param("userId", userId).update();
    }

    public Optional<Expense> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM expenses WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(ExpenseRepository::map)
                .optional();
    }

    /** Newest day first; on the same day, the last one written down first. */
    public List<Expense> list(UUID userId, int offset, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM expenses WHERE user_id = :userId "
                        + "ORDER BY spent_on DESC, created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("userId", userId)
                .param("limit", limit)
                .param("offset", offset)
                .query(ExpenseRepository::map)
                .list();
    }

    public Map<YearMonth, Money> totalsByMonth(UUID userId, LocalDate until) {
        return jdbc.sql("""
                        SELECT date_trunc('month', spent_on)::date AS month, SUM(amount)::bigint AS total
                        FROM expenses WHERE user_id = :userId AND spent_on <= :until GROUP BY 1
                        """)
                .param("userId", userId)
                .param("until", until)
                .query((rs, n) -> Map.entry(YearMonth.from(rs.getObject("month", LocalDate.class)),
                        Money.vnd(rs.getLong("total"))))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Largest first. */
    public Map<String, Money> totalsByCategory(UUID userId, LocalDate until) {
        Map<String, Money> totals = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT category, SUM(amount)::bigint AS total FROM expenses
                        WHERE user_id = :userId AND spent_on <= :until
                        GROUP BY category ORDER BY total DESC, category
                        """)
                .param("userId", userId)
                .param("until", until)
                .query((rs, n) -> Map.entry(rs.getString("category"), Money.vnd(rs.getLong("total"))))
                .list()
                .forEach(total -> totals.put(total.getKey(), total.getValue()));
        return totals;
    }

    private static Expense map(ResultSet rs, int row) throws SQLException {
        return new Expense(rs.getObject("id", UUID.class),
                Money.of(rs.getLong("amount"), CurrencyCode.valueOf(rs.getString("currency"))),
                rs.getString("category"), rs.getString("description"), rs.getObject("spent_on", LocalDate.class));
    }
}
