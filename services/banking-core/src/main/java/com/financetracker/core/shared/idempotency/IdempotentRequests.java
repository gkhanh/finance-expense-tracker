package com.financetracker.core.shared.idempotency;

import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.shared.web.Db;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a write request at most once per {@code (user, Idempotency-Key)} (ADR-010).
 *
 * <p>Mobile networks drop responses: the client cannot tell "the transfer failed" from "the
 * transfer happened but the answer got lost", so it retries. With an idempotency key, the retry
 * returns the stored answer of the first request instead of sending the money twice.
 *
 * <p>How it stays correct:
 * <ul>
 *   <li>The key row is inserted <b>in the same transaction as the effect</b>. Either both commit
 *       or neither does: there is no "key saved, transfer lost" or "transfer saved, key lost".</li>
 *   <li>Two parallel requests with the same key: the second {@code INSERT} waits on the primary
 *       key until the first transaction ends. If it committed, the second sees the stored
 *       response and replays it; if it rolled back, the second simply runs.</li>
 *   <li>The request body is hashed. The same key with a different body is a client bug
 *       (or an attack) and gets 422 instead of a misleading replay.</li>
 *   <li>Only successful results are stored. A rejected request (no money, over a limit) rolled
 *       back without effect, so retrying it is safe and is evaluated again.</li>
 * </ul>
 */
@Component
public class IdempotentRequests {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public IdempotentRequests(JdbcClient jdbc, JsonMapper json, TransactionTemplate transactions, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
        this.clock = clock;
    }

    private record Stored(String requestHash, Integer status, String body) {}

    /**
     * @param userId    the authenticated user (keys are scoped per user)
     * @param key       the client's Idempotency-Key header value
     * @param operation name of the operation, part of the request hash (a key used for a top-up
     *                  cannot be replayed as a transfer)
     * @param request   the request body, hashed to detect a reused key
     * @param status    HTTP status of a successful result
     * @param action    the effect; runs inside the transaction opened here
     */
    public ResponseEntity<String> execute(UUID userId, String key, String operation, Object request,
                                          HttpStatus status, Supplier<?> action) {
        validate(key);
        String requestHash = sha256(operation + "\n" + json.writeValueAsString(request));
        return transactions.execute(tx -> {
            Optional<Stored> previous = claim(userId, key, requestHash);
            if (previous.isPresent()) {
                Stored stored = previous.get();
                return ResponseEntity.status(stored.status())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(REPLAYED_HEADER, "true")
                        .body(stored.body());
            }
            String body = json.writeValueAsString(action.get());
            jdbc.sql("UPDATE idempotency_keys SET response_status = :status, response_body = :body "
                            + "WHERE user_id = :userId AND idem_key = :key")
                    .param("status", status.value())
                    .param("body", body)
                    .param("userId", userId)
                    .param("key", key)
                    .update();
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
        });
    }

    private static void validate(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("idempotency_key_required",
                    "The " + HEADER + " header is required for this request.");
        }
        if (!VALID_KEY.matcher(key).matches()) {
            throw ApiException.badRequest("idempotency_key_invalid",
                    "The " + HEADER + " header must be 8 to 64 letters, digits, '-' or '_'.");
        }
    }

    /** Empty when this request is the first with the key; the stored response otherwise. */
    private Optional<Stored> claim(UUID userId, String key, String requestHash) {
        int inserted = jdbc.sql("""
                        INSERT INTO idempotency_keys (user_id, idem_key, request_hash, created_at)
                        VALUES (:userId, :key, :hash, :now)
                        ON CONFLICT (user_id, idem_key) DO NOTHING
                        """)
                .param("userId", userId)
                .param("key", key)
                .param("hash", requestHash)
                .param("now", Db.ts(clock.instant()))
                .update();
        if (inserted == 1) {
            return Optional.empty();
        }
        Stored stored = jdbc.sql("SELECT request_hash, response_status, response_body FROM idempotency_keys "
                        + "WHERE user_id = :userId AND idem_key = :key")
                .param("userId", userId)
                .param("key", key)
                .query((rs, n) -> new Stored(rs.getString("request_hash"),
                        (Integer) rs.getObject("response_status"), rs.getString("response_body")))
                .single();
        if (!stored.requestHash().equals(requestHash)) {
            throw ApiException.unprocessable("idempotency_key_reused",
                    "This " + HEADER + " was already used for a different request.");
        }
        if (stored.status() == null) {
            // Cannot happen: the key and its response commit in one transaction.
            throw new IllegalStateException("Idempotency key without a stored response");
        }
        return Optional.of(stored);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
