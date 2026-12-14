package com.financetracker.identity.token;

import com.financetracker.identity.web.Db;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL access to {@code refresh_tokens}. Only SHA-256 hashes of tokens are stored. */
@Repository
public class RefreshTokenRepository {

    public record StoredToken(UUID id, UUID userId, UUID familyId, Instant mfaAuthenticatedAt,
                              Instant expiresAt, Instant rotatedAt, Instant revokedAt) {}

    private final JdbcClient jdbc;

    public RefreshTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID userId, UUID familyId, String tokenHash, Instant mfaAt,
                       Instant expiresAt, Instant now) {
        jdbc.sql("""
                INSERT INTO refresh_tokens (id, user_id, family_id, token_hash, mfa_authenticated_at, expires_at, created_at)
                VALUES (:id, :userId, :familyId, :hash, :mfaAt, :expiresAt, :now)
                """)
                .param("id", id)
                .param("userId", userId)
                .param("familyId", familyId)
                .param("hash", tokenHash)
                .param("mfaAt", Db.ts(mfaAt))
                .param("expiresAt", Db.ts(expiresAt))
                .param("now", Db.ts(now))
                .update();
    }

    /**
     * Loads a token and locks its row until the transaction ends, so two refreshes with the same
     * token are processed one after the other: the second one sees "already rotated".
     */
    public Optional<StoredToken> findByHashForUpdate(String tokenHash) {
        return jdbc.sql("SELECT * FROM refresh_tokens WHERE token_hash = :hash FOR UPDATE")
                .param("hash", tokenHash)
                .query((rs, row) -> new StoredToken(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getObject("family_id", UUID.class),
                        Db.instant(rs, "mfa_authenticated_at"),
                        Db.instant(rs, "expires_at"),
                        Db.instant(rs, "rotated_at"),
                        Db.instant(rs, "revoked_at")))
                .optional();
    }

    public void markRotated(UUID id, Instant now) {
        jdbc.sql("UPDATE refresh_tokens SET rotated_at = :now WHERE id = :id")
                .param("now", Db.ts(now))
                .param("id", id)
                .update();
    }

    public int revokeFamily(UUID familyId, Instant now) {
        return jdbc.sql("UPDATE refresh_tokens SET revoked_at = :now WHERE family_id = :familyId AND revoked_at IS NULL")
                .param("now", Db.ts(now))
                .param("familyId", familyId)
                .update();
    }

    public int revokeAllForUser(UUID userId, Instant now) {
        return jdbc.sql("UPDATE refresh_tokens SET revoked_at = :now WHERE user_id = :userId AND revoked_at IS NULL")
                .param("now", Db.ts(now))
                .param("userId", userId)
                .update();
    }
}
