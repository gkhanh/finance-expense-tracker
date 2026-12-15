package com.financetracker.core.withdrawal.internal;

import com.financetracker.core.shared.web.Db;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of the withdrawals table. Every status change is a conditional UPDATE. */
@Repository
public class WithdrawalRepository {

    public enum Status { REQUESTED, SENT, COMPLETED, FAILED }

    public record Withdrawal(UUID id, UUID userId, long amount, String currency, String beneficiaryAccount,
                             String beneficiaryName, Status status, UUID bankPayoutId, int attempts,
                             String failureReason, Instant createdAt, Instant updatedAt) {}

    private final JdbcClient jdbc;

    public WithdrawalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Withdrawal w) {
        jdbc.sql("""
                        INSERT INTO withdrawals (id, user_id, amount, currency, beneficiary_account, beneficiary_name,
                                                 status, attempts, next_attempt_at, created_at, updated_at)
                        VALUES (:id, :user, :amount, :currency, :account, :name, 'REQUESTED', 0, :now, :now, :now)
                        """)
                .param("id", w.id())
                .param("user", w.userId())
                .param("amount", w.amount())
                .param("currency", w.currency())
                .param("account", w.beneficiaryAccount())
                .param("name", w.beneficiaryName())
                .param("now", Db.ts(w.createdAt()))
                .update();
    }

    public Optional<Withdrawal> findById(UUID id) {
        return jdbc.sql("SELECT * FROM withdrawals WHERE id = :id").param("id", id).query(WithdrawalRepository::map).optional();
    }

    List<Withdrawal> findByUser(UUID userId, int limit) {
        return jdbc.sql("SELECT * FROM withdrawals WHERE user_id = :user ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("user", userId).param("limit", limit).query(WithdrawalRepository::map).list();
    }

    /**
     * Claims due REQUESTED withdrawals for one dispatch round, in a single statement (so in its
     * own short transaction): attempts + 1 and the next attempt pushed back by 2^attempts
     * seconds, at most 5 minutes. SKIP LOCKED: two dispatchers never claim the same row. If this
     * instance dies during the HTTP call, the row simply comes due again later.
     */
    List<Withdrawal> claimDue(Instant now, int limit) {
        return jdbc.sql("""
                        UPDATE withdrawals
                        SET attempts = attempts + 1,
                            next_attempt_at = :now + make_interval(secs => LEAST(300, power(2, attempts))),
                            updated_at = :now
                        WHERE id IN (SELECT id FROM withdrawals
                                     WHERE status = 'REQUESTED' AND next_attempt_at <= :now
                                     ORDER BY next_attempt_at LIMIT :limit
                                     FOR UPDATE SKIP LOCKED)
                        RETURNING *
                        """)
                .param("now", Db.ts(now))
                .param("limit", limit)
                .query(WithdrawalRepository::map)
                .list();
    }

    /** REQUESTED → SENT. Zero rows when a webhook already finished it (it arrived first). */
    boolean markSent(UUID id, UUID payoutId, Instant now) {
        return jdbc.sql("""
                        UPDATE withdrawals SET status = 'SENT', bank_payout_id = :payout, updated_at = :now
                        WHERE id = :id AND status = 'REQUESTED'
                        """)
                .param("payout", payoutId).param("now", Db.ts(now)).param("id", id)
                .update() == 1;
    }

    /**
     * REQUESTED or SENT → COMPLETED / FAILED, returning the row only if this call made the
     * change. A second, late or contradicting message finds the row final and changes nothing.
     */
    Optional<Withdrawal> finish(UUID id, Status status, UUID payoutId, String failureReason, Instant now) {
        return jdbc.sql("""
                        UPDATE withdrawals
                        SET status = :status, bank_payout_id = COALESCE(:payout, bank_payout_id),
                            failure_reason = :reason, updated_at = :now
                        WHERE id = :id AND status IN ('REQUESTED', 'SENT')
                        RETURNING *
                        """)
                .param("status", status.name())
                .param("payout", payoutId)
                .param("reason", failureReason)
                .param("now", Db.ts(now))
                .param("id", id)
                .query(WithdrawalRepository::map)
                .optional();
    }

    /** SENT for longer than {@code age}: the bank's webhook may be lost. */
    List<Withdrawal> findSentBefore(Instant cutoff, int limit) {
        return jdbc.sql("SELECT * FROM withdrawals WHERE status = 'SENT' AND updated_at < :cutoff ORDER BY updated_at LIMIT :limit")
                .param("cutoff", Db.ts(cutoff)).param("limit", limit).query(WithdrawalRepository::map).list();
    }

    public boolean hasOpen(UUID userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM withdrawals WHERE user_id = :user AND status IN ('REQUESTED', 'SENT'))")
                .param("user", userId)
                .query(Boolean.class)
                .single();
    }

    /** Not final, and created before {@code cutoff} or still refused after {@code attempts} tries. */
    public List<Withdrawal> findOpen(Instant cutoff, int attempts, int limit) {
        return jdbc.sql("""
                        SELECT * FROM withdrawals
                        WHERE status IN ('REQUESTED', 'SENT')
                          AND (created_at < :cutoff OR (status = 'REQUESTED' AND attempts >= :attempts))
                        ORDER BY created_at LIMIT :limit
                        """)
                .param("cutoff", Db.ts(cutoff))
                .param("attempts", attempts)
                .param("limit", limit)
                .query(WithdrawalRepository::map)
                .list();
    }

    /** The bank still has it pending: look again after another {@code stuckAfter}. */
    void touch(UUID id, Instant now) {
        jdbc.sql("UPDATE withdrawals SET updated_at = :now WHERE id = :id AND status = 'SENT'")
                .param("now", Db.ts(now)).param("id", id).update();
    }

    private static Withdrawal map(ResultSet rs, int n) throws SQLException {
        return new Withdrawal(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getLong("amount"),
                rs.getString("currency"), rs.getString("beneficiary_account"), rs.getString("beneficiary_name"),
                Status.valueOf(rs.getString("status")), rs.getObject("bank_payout_id", UUID.class), rs.getInt("attempts"),
                rs.getString("failure_reason"), Db.instant(rs, "created_at"), Db.instant(rs, "updated_at"));
    }
}
