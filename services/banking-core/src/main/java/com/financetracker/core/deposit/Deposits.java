package com.financetracker.core.deposit;

import com.financetracker.core.shared.web.Db;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read API of the deposit module for other modules (reconciliation). */
@Service
public class Deposits {

    /** @param matched false if the money came in for an account number we do not know */
    public record Deposit(UUID id, UUID bankTransactionId, boolean matched) {}

    private final JdbcClient jdbc;

    public Deposits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Deposits recorded in [from, to). */
    @Transactional(readOnly = true)
    public List<Deposit> recordedBetween(Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT id, bank_transaction_id, status FROM deposits
                        WHERE created_at >= :from AND created_at < :to
                        """)
                .param("from", Db.ts(from))
                .param("to", Db.ts(to))
                .query((rs, n) -> new Deposit(rs.getObject("id", UUID.class),
                        rs.getObject("bank_transaction_id", UUID.class), rs.getString("status").equals("COMPLETED")))
                .list();
    }
}
