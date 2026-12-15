package com.financetracker.banksim.statement;

import com.financetracker.banksim.web.Db;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Finance Tracker's account statement at the bank. Every movement of real money writes a line:
 * CREDIT when a customer's transfer arrives, DEBIT when a payout settles. Reconciliation (M4)
 * compares these lines with the ledger.
 */
@Component
public class Statement {

    public enum Direction { CREDIT, DEBIT }

    public record Line(UUID id, Direction direction, long amount, String currency, String counterparty,
                       String reference, UUID transactionId, Instant createdAt) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    public Statement(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void add(Direction direction, long amount, String currency, String counterparty, String reference,
                    UUID transactionId) {
        jdbc.sql("""
                        INSERT INTO statement_lines (id, direction, amount, currency, counterparty, reference,
                                                     transaction_id, created_at)
                        VALUES (:id, :direction, :amount, :currency, :counterparty, :reference, :transaction, :now)
                        """)
                .param("id", UUID.randomUUID())
                .param("direction", direction.name())
                .param("amount", amount)
                .param("currency", currency)
                .param("counterparty", counterparty)
                .param("reference", reference)
                .param("transaction", transactionId)
                .param("now", Db.ts(clock.instant()))
                .update();
    }

    public List<Line> between(Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT * FROM statement_lines WHERE created_at >= :from AND created_at < :to
                        ORDER BY created_at, id
                        """)
                .param("from", Db.ts(from))
                .param("to", Db.ts(to))
                .query((rs, n) -> new Line(rs.getObject("id", UUID.class), Direction.valueOf(rs.getString("direction")),
                        rs.getLong("amount"), rs.getString("currency"), rs.getString("counterparty"),
                        rs.getString("reference"), rs.getObject("transaction_id", UUID.class), Db.instant(rs, "created_at")))
                .list();
    }

    @RestController
    static class StatementController {

        private final Statement statement;

        StatementController(Statement statement) {
            this.statement = statement;
        }

        @GetMapping("/v1/statement")
        List<Line> lines(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
            return statement.between(from, to);
        }
    }
}
