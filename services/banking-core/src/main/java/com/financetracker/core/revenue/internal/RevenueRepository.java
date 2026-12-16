package com.financetracker.core.revenue.internal;

import com.financetracker.core.revenue.Revenue;
import com.financetracker.core.shared.web.Db;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every statement names the owner: there is no way to reach a record by its id alone. */
@Repository
public class RevenueRepository {

    private static final String COLUMNS = "id, amount, currency, source, received_on";

    private final JdbcClient jdbc;

    public RevenueRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, Revenue revenue, Instant now) {
        jdbc.sql("""
                        INSERT INTO revenues (id, user_id, amount, currency, source, received_on, created_at)
                        VALUES (:id, :userId, :amount, :currency, :source, :day, :now)
                        """)
                .param("id", revenue.id())
                .param("userId", userId)
                .param("amount", revenue.amount().amount())
                .param("currency", revenue.amount().currency().name())
                .param("source", revenue.source())
                .param("day", revenue.date())
                .param("now", Db.ts(now))
                .update();
    }

    /** @return false if this customer has no such record */
    public boolean update(UUID userId, Revenue revenue) {
        return jdbc.sql("""
                        UPDATE revenues SET amount = :amount, currency = :currency, source = :source, received_on = :day
                        WHERE id = :id AND user_id = :userId
                        """)
                .param("id", revenue.id())
                .param("userId", userId)
                .param("amount", revenue.amount().amount())
                .param("currency", revenue.amount().currency().name())
                .param("source", revenue.source())
                .param("day", revenue.date())
                .update() == 1;
    }

    /** @return false if this customer has no such record */
    public boolean delete(UUID userId, UUID id) {
        return jdbc.sql("DELETE FROM revenues WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .update() == 1;
    }

    public void deleteAll(UUID userId) {
        jdbc.sql("DELETE FROM revenues WHERE user_id = :userId").param("userId", userId).update();
    }

    public Optional<Revenue> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM revenues WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(RevenueRepository::map)
                .optional();
    }

    /** Newest day first; on the same day, the last one written down first. */
    public List<Revenue> list(UUID userId, int offset, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM revenues WHERE user_id = :userId "
                        + "ORDER BY received_on DESC, created_at DESC, id LIMIT :limit OFFSET :offset")
                .param("userId", userId)
                .param("limit", limit)
                .param("offset", offset)
                .query(RevenueRepository::map)
                .list();
    }

    public Map<YearMonth, Money> totalsByMonth(UUID userId, LocalDate until) {
        return jdbc.sql("""
                        SELECT date_trunc('month', received_on)::date AS month, SUM(amount)::bigint AS total
                        FROM revenues WHERE user_id = :userId AND received_on <= :until GROUP BY 1
                        """)
                .param("userId", userId)
                .param("until", until)
                .query((rs, n) -> Map.entry(YearMonth.from(rs.getObject("month", LocalDate.class)),
                        Money.vnd(rs.getLong("total"))))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static Revenue map(ResultSet rs, int row) throws SQLException {
        return new Revenue(rs.getObject("id", UUID.class),
                Money.of(rs.getLong("amount"), CurrencyCode.valueOf(rs.getString("currency"))),
                rs.getString("source"), rs.getObject("received_on", LocalDate.class));
    }
}
