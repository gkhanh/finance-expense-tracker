package com.financetracker.core.ledger.internal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

/**
 * Position in a statement for keyset pagination: the {@code (created_at, id)} of the last line
 * the client has seen. The next page is "everything strictly older than this".
 *
 * <p>Why not {@code OFFSET}: the database must read and throw away every skipped row (page 500
 * reads 10,000 rows), and a new transfer arriving between two page loads shifts every row,
 * so the client sees a line twice or misses one. A keyset cursor reads only the rows it
 * returns (through the {@code (account_id, created_at DESC, id DESC)} index) and is stable.
 *
 * <p>The client gets it as an opaque base64url string: it must not build or edit cursors.
 */
public record HistoryCursor(Instant createdAt, UUID id) {

    public String encode() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, createdAt);
        String raw = micros + "~" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.US_ASCII));
    }

    /** @throws IllegalArgumentException if the text is not a cursor produced by {@link #encode()} */
    public static HistoryCursor decode(String text) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.US_ASCII);
            int separator = raw.indexOf('~');
            long micros = Long.parseLong(raw.substring(0, separator));
            UUID id = UUID.fromString(raw.substring(separator + 1));
            return new HistoryCursor(Instant.EPOCH.plus(micros, ChronoUnit.MICROS), id);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid cursor", e);
        }
    }
}
