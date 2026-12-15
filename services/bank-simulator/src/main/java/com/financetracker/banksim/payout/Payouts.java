package com.financetracker.banksim.payout;

import com.financetracker.banksim.config.ChaosSettings;
import com.financetracker.banksim.statement.Statement;
import com.financetracker.banksim.web.ApiException;
import com.financetracker.banksim.web.Db;
import com.financetracker.banksim.webhook.Webhooks;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payouts: Finance Tracker asks the bank to send money from its account to a customer's bank
 * account. Accepted at once (PENDING), settled later by {@link #settleDue}, like a real
 * interbank transfer.
 *
 * <p>The idempotency key is the heart of it. Finance Tracker retries a payout when the answer
 * does not come back (timeout, 5xx), and it cannot know whether the bank already has it. A
 * retry with the same key and body returns the existing payout; it never pays twice.
 */
@Service
public class Payouts {

    public enum Status { PENDING, SETTLED, FAILED }

    public record Request(long amount, String currency, String beneficiaryAccount, String beneficiaryName,
                          String reference) {}

    public record Payout(UUID id, Status status, long amount, String currency, String beneficiaryAccount,
                         String beneficiaryName, String reference, String failureReason, Instant createdAt,
                         Instant updatedAt) {}

    /** An account number starting with this always fails: a deterministic failure for demos and tests. */
    public static final String FAILING_ACCOUNT_PREFIX = "000";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ChaosSettings chaos;
    private final Statement statement;
    private final Webhooks webhooks;

    public Payouts(JdbcClient jdbc, Clock clock, ChaosSettings chaos, Statement statement, Webhooks webhooks) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.chaos = chaos;
        this.statement = statement;
        this.webhooks = webhooks;
    }

    /**
     * Creates the payout, or returns the one this key already created. The INSERT ... ON CONFLICT
     * DO NOTHING followed by a SELECT is safe under concurrency: two parallel requests with the
     * same key both end up reading the single row the unique index let through.
     */
    @Transactional
    public Payout create(String idempotencyKey, Request request) {
        String hash = hash(request);
        Instant now = clock.instant();
        jdbc.sql("""
                        INSERT INTO payouts (id, idem_key, request_hash, amount, currency, beneficiary_account,
                                             beneficiary_name, reference, status, settle_at, created_at, updated_at)
                        VALUES (:id, :key, :hash, :amount, :currency, :account, :name, :reference, 'PENDING',
                                :settleAt, :now, :now)
                        ON CONFLICT (idem_key) DO NOTHING
                        """)
                .param("id", UUID.randomUUID())
                .param("key", idempotencyKey)
                .param("hash", hash)
                .param("amount", request.amount())
                .param("currency", request.currency())
                .param("account", request.beneficiaryAccount())
                .param("name", request.beneficiaryName())
                .param("reference", request.reference())
                .param("settleAt", Db.ts(now.plusMillis(chaos.get().settleDelayMs())))
                .param("now", Db.ts(now))
                .update();
        String storedHash = jdbc.sql("SELECT request_hash FROM payouts WHERE idem_key = :key")
                .param("key", idempotencyKey).query(String.class).single();
        if (!storedHash.equals(hash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                    "This Idempotency-Key was used for a different payout.");
        }
        return jdbc.sql("SELECT * FROM payouts WHERE idem_key = :key")
                .param("key", idempotencyKey).query(Payouts::map).single();
    }

    public Optional<Payout> find(UUID id) {
        return jdbc.sql("SELECT * FROM payouts WHERE id = :id").param("id", id).query(Payouts::map).optional();
    }

    /**
     * Settles every PENDING payout whose time has come. SKIP LOCKED lets two settler runs work
     * side by side without settling the same payout twice; the statement line and the webhook
     * are written in the same transaction as the status change.
     */
    @Transactional
    public int settleDue() {
        Instant now = clock.instant();
        List<Payout> due = jdbc.sql("""
                        SELECT * FROM payouts WHERE status = 'PENDING' AND settle_at <= :now
                        ORDER BY settle_at LIMIT 100 FOR UPDATE SKIP LOCKED
                        """)
                .param("now", Db.ts(now))
                .query(Payouts::map)
                .list();
        for (Payout payout : due) {
            String failure = failureReason(payout);
            Status status = failure == null ? Status.SETTLED : Status.FAILED;
            jdbc.sql("UPDATE payouts SET status = :status, failure_reason = :reason, updated_at = :now WHERE id = :id")
                    .param("status", status.name())
                    .param("reason", failure)
                    .param("now", Db.ts(now))
                    .param("id", payout.id())
                    .update();
            if (status == Status.SETTLED) {
                statement.add(Statement.Direction.DEBIT, payout.amount(), payout.currency(),
                        payout.beneficiaryName() + " " + payout.beneficiaryAccount(), payout.reference(),
                        payout.id());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("payoutId", payout.id());
            data.put("reference", payout.reference());
            data.put("amount", payout.amount());
            data.put("currency", payout.currency());
            data.put("status", status.name());
            data.put("failureReason", failure);
            data.put("occurredAt", now.toString());
            webhooks.enqueue(status == Status.SETTLED ? "payout.settled" : "payout.failed", data);
        }
        return due.size();
    }

    private String failureReason(Payout payout) {
        if (payout.beneficiaryAccount().startsWith(FAILING_ACCOUNT_PREFIX)) {
            return "Beneficiary account closed";
        }
        if (ThreadLocalRandom.current().nextDouble() < chaos.get().payoutFailureRate()) {
            return "Rejected by the beneficiary bank";
        }
        return null;
    }

    /** SHA-256 of the fields that define the payout; a retry must send exactly the same ones. */
    static String hash(Request r) {
        String canonical = String.join("\n", Long.toString(r.amount()), r.currency(), r.beneficiaryAccount(),
                r.beneficiaryName(), r.reference());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Payout map(ResultSet rs, int n) throws SQLException {
        return new Payout(rs.getObject("id", UUID.class), Status.valueOf(rs.getString("status")), rs.getLong("amount"),
                rs.getString("currency"), rs.getString("beneficiary_account"), rs.getString("beneficiary_name"),
                rs.getString("reference"), rs.getString("failure_reason"), Db.instant(rs, "created_at"),
                Db.instant(rs, "updated_at"));
    }
}
