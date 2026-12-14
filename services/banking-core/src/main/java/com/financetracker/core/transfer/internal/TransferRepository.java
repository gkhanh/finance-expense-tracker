package com.financetracker.core.transfer.internal;

import com.financetracker.core.shared.web.Db;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransferRepository {

    private final JdbcClient jdbc;

    public TransferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record TransferRow(UUID id, UUID senderId, UUID recipientId, Money amount, String note,
                              UUID journalEntryId, Instant createdAt) {}

    public void insert(TransferRow t) {
        jdbc.sql("""
                        INSERT INTO transfers (id, sender_id, recipient_id, amount, currency, note, journal_entry_id, created_at)
                        VALUES (:id, :sender, :recipient, :amount, :currency, :note, :entry, :createdAt)
                        """)
                .param("id", t.id())
                .param("sender", t.senderId())
                .param("recipient", t.recipientId())
                .param("amount", t.amount().amount())
                .param("currency", t.amount().currency().name())
                .param("note", t.note())
                .param("entry", t.journalEntryId())
                .param("createdAt", Db.ts(t.createdAt()))
                .update();
    }

    /** Total sent by this customer since {@code since}. Served by the (sender_id, created_at) index. */
    public Money sentSince(UUID senderId, Instant since, CurrencyCode currency) {
        long total = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM transfers "
                        + "WHERE sender_id = :sender AND currency = :currency AND created_at >= :since")
                .param("sender", senderId)
                .param("currency", currency.name())
                .param("since", Db.ts(since))
                .query(Long.class)
                .single();
        return Money.of(total, currency);
    }

    public Optional<TransferRow> findById(UUID id) {
        return jdbc.sql("SELECT * FROM transfers WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new TransferRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sender_id", UUID.class),
                        rs.getObject("recipient_id", UUID.class),
                        Money.of(rs.getLong("amount"), CurrencyCode.parse(rs.getString("currency"))),
                        rs.getString("note"),
                        rs.getObject("journal_entry_id", UUID.class),
                        Db.instant(rs, "created_at")))
                .optional();
    }
}
