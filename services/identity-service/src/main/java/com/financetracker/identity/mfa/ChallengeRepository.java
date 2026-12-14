package com.financetracker.identity.mfa;

import com.financetracker.identity.web.Db;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL access to {@code auth_challenges}. The security rules ("at most 5 attempts", "single use",
 * "expires") are enforced by the WHERE clauses of single atomic statements, so parallel requests
 * cannot slip past them (no read-check-write race).
 */
@Repository
public class ChallengeRepository {

    public enum Purpose { LOGIN, PASSWORD_RESET }

    /** A challenge after one attempt was successfully reserved. */
    public record Attempt(UUID userId, String otpHash) {}

    public record ActiveChallenge(UUID id, UUID userId) {}

    private static final String STILL_VALID =
            "consumed_at IS NULL AND expires_at > :now AND attempts < max_attempts";

    private final JdbcClient jdbc;

    public ChallengeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID userId, Purpose purpose, Instant now, Instant expiresAt, String otpHash) {
        jdbc.sql("""
                INSERT INTO auth_challenges (id, user_id, purpose, otp_hash, otp_sends, expires_at, created_at)
                VALUES (:id, :userId, :purpose, :otpHash, :sends, :expiresAt, :now)
                """)
                .param("id", id)
                .param("userId", userId)
                .param("purpose", purpose.name())
                .param("otpHash", otpHash)
                .param("sends", otpHash == null ? 0 : 1)
                .param("expiresAt", Db.ts(expiresAt))
                .param("now", Db.ts(now))
                .update();
    }

    public Optional<ActiveChallenge> findActive(UUID id, Purpose purpose, Instant now) {
        return jdbc.sql("SELECT id, user_id FROM auth_challenges WHERE id = :id AND purpose = :purpose AND " + STILL_VALID)
                .param("id", id)
                .param("purpose", purpose.name())
                .param("now", Db.ts(now))
                .query((rs, row) -> new ActiveChallenge(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class)))
                .optional();
    }

    /**
     * Stores a new emailed code for the challenge, at most {@code maxSends} times per challenge
     * (so one challenge cannot be used to spam a mailbox). Returns false if not allowed.
     */
    public boolean storeOtp(UUID id, Purpose purpose, String otpHash, int maxSends, Instant now) {
        return jdbc.sql("UPDATE auth_challenges SET otp_hash = :hash, otp_sends = otp_sends + 1 "
                        + "WHERE id = :id AND purpose = :purpose AND otp_sends < :maxSends AND " + STILL_VALID)
                .param("hash", otpHash)
                .param("id", id)
                .param("purpose", purpose.name())
                .param("maxSends", maxSends)
                .param("now", Db.ts(now))
                .update() == 1;
    }

    /**
     * Uses up one attempt <em>before</em> the code is checked, and returns the data needed to
     * check it. Empty means the challenge is unknown, expired, already used or out of attempts.
     * Counting first means a wrong guess always costs an attempt, even if the request then fails.
     */
    public Optional<Attempt> reserveAttempt(UUID id, Purpose purpose, Instant now) {
        return jdbc.sql("UPDATE auth_challenges SET attempts = attempts + 1 "
                        + "WHERE id = :id AND purpose = :purpose AND " + STILL_VALID
                        + " RETURNING user_id, otp_hash")
                .param("id", id)
                .param("purpose", purpose.name())
                .param("now", Db.ts(now))
                .query((rs, row) -> new Attempt(rs.getObject("user_id", UUID.class), rs.getString("otp_hash")))
                .optional();
    }

    /** Marks the challenge used. False if another request consumed it first. */
    public boolean consume(UUID id, Instant now) {
        return jdbc.sql("UPDATE auth_challenges SET consumed_at = :now WHERE id = :id AND consumed_at IS NULL")
                .param("now", Db.ts(now))
                .param("id", id)
                .update() == 1;
    }
}
