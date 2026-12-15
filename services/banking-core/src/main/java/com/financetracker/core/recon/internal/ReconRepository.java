package com.financetracker.core.recon.internal;

import com.financetracker.core.shared.web.Db;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the recon module. */
@Repository
public class ReconRepository {

    public enum Kind { MISSING_IN_LEDGER, MISSING_AT_BANK, AMOUNT_MISMATCH, UNMATCHED_DEPOSIT }

    public enum Status { OPEN, RESOLVED }

    public record Run(LocalDate businessDate, int bankLines, int ledgerEntries, long bankNet, long ledgerNet,
                      int differences, Instant finishedAt) {}

    /** A difference as a run finds it; {@code key} is the same every time it is found. */
    record Finding(String key, LocalDate businessDate, Kind kind, UUID bankLineId, UUID journalEntryId,
                   Long bankAmount, Long ledgerAmount, String currency, String details, Instant occurredAt) {}

    public record Issue(UUID id, String key, LocalDate businessDate, Kind kind, UUID bankLineId, UUID journalEntryId,
                        Long bankAmount, Long ledgerAmount, String currency, String details, Instant occurredAt,
                        Status status, String resolution, String resolvedBy, Instant resolvedAt) {}

    private final JdbcClient jdbc;

    public ReconRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void saveRun(Run run) {
        jdbc.sql("""
                        INSERT INTO recon_runs (business_date, bank_lines, ledger_entries, bank_net, ledger_net,
                                                differences, finished_at)
                        VALUES (:date, :bankLines, :ledgerEntries, :bankNet, :ledgerNet, :differences, :finishedAt)
                        ON CONFLICT (business_date) DO UPDATE SET
                            bank_lines = EXCLUDED.bank_lines, ledger_entries = EXCLUDED.ledger_entries,
                            bank_net = EXCLUDED.bank_net, ledger_net = EXCLUDED.ledger_net,
                            differences = EXCLUDED.differences, finished_at = EXCLUDED.finished_at
                        """)
                .param("date", run.businessDate())
                .param("bankLines", run.bankLines())
                .param("ledgerEntries", run.ledgerEntries())
                .param("bankNet", run.bankNet())
                .param("ledgerNet", run.ledgerNet())
                .param("differences", run.differences())
                .param("finishedAt", Db.ts(run.finishedAt()))
                .update();
    }

    /** Does nothing if the issue is known, so one that a person resolved stays resolved. */
    void insertIfNew(Finding finding, Instant now) {
        jdbc.sql("""
                        INSERT INTO recon_issues (id, issue_key, business_date, kind, bank_line_id, journal_entry_id,
                                                  bank_amount, ledger_amount, currency, details, occurred_at, status,
                                                  created_at)
                        VALUES (:id, :key, :date, :kind, :bankLine, :entry, :bankAmount, :ledgerAmount, :currency,
                                :details, :occurredAt, 'OPEN', :now)
                        ON CONFLICT (issue_key) DO NOTHING
                        """)
                .param("id", UUID.randomUUID())
                .param("key", finding.key())
                .param("date", finding.businessDate())
                .param("kind", finding.kind().name())
                .param("bankLine", finding.bankLineId())
                .param("entry", finding.journalEntryId())
                .param("bankAmount", finding.bankAmount())
                .param("ledgerAmount", finding.ledgerAmount())
                .param("currency", finding.currency())
                .param("details", finding.details())
                .param("occurredAt", Db.ts(finding.occurredAt()))
                .param("now", Db.ts(now))
                .update();
    }

    List<Issue> openOn(LocalDate date) {
        return jdbc.sql("SELECT * FROM recon_issues WHERE business_date = :date AND status = 'OPEN' ORDER BY occurred_at")
                .param("date", date)
                .query(ReconRepository::issue)
                .list();
    }

    /** OPEN to RESOLVED. False if it was not open: the first reason stays. */
    boolean resolve(UUID id, String resolution, String by, Instant now) {
        return jdbc.sql("""
                        UPDATE recon_issues SET status = 'RESOLVED', resolution = :resolution, resolved_by = :by,
                                                resolved_at = :now
                        WHERE id = :id AND status = 'OPEN'
                        """)
                .param("resolution", resolution)
                .param("by", by)
                .param("now", Db.ts(now))
                .param("id", id)
                .update() == 1;
    }

    Optional<Issue> find(UUID id) {
        return jdbc.sql("SELECT * FROM recon_issues WHERE id = :id")
                .param("id", id)
                .query(ReconRepository::issue)
                .optional();
    }

    Optional<Run> findRun(LocalDate date) {
        return jdbc.sql("SELECT * FROM recon_runs WHERE business_date = :date")
                .param("date", date)
                .query(ReconRepository::run)
                .optional();
    }

    private static Run run(ResultSet rs, int n) throws SQLException {
        return new Run(rs.getObject("business_date", LocalDate.class), rs.getInt("bank_lines"),
                rs.getInt("ledger_entries"), rs.getLong("bank_net"), rs.getLong("ledger_net"),
                rs.getInt("differences"), Db.instant(rs, "finished_at"));
    }

    private static Issue issue(ResultSet rs, int n) throws SQLException {
        return new Issue(rs.getObject("id", UUID.class), rs.getString("issue_key"),
                rs.getObject("business_date", LocalDate.class), Kind.valueOf(rs.getString("kind")),
                rs.getObject("bank_line_id", UUID.class), rs.getObject("journal_entry_id", UUID.class),
                Db.nullableLong(rs, "bank_amount"), Db.nullableLong(rs, "ledger_amount"), rs.getString("currency"),
                rs.getString("details"), Db.instant(rs, "occurred_at"), Status.valueOf(rs.getString("status")),
                rs.getString("resolution"), rs.getString("resolved_by"), Db.instant(rs, "resolved_at"));
    }
}
