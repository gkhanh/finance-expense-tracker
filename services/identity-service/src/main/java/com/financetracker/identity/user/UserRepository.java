package com.financetracker.identity.user;

import com.financetracker.identity.web.Db;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL access to {@code users}. Lookups by username and email are case-insensitive. */
@Repository
public class UserRepository {

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserts a new user. Duplicates are rejected by the unique indexes on lower(username) and
     * lower(email), and Spring surfaces them as {@code DuplicateKeyException}.
     */
    public void insert(UUID id, String username, String email, String passwordHash, Instant now) {
        jdbc.sql("""
                INSERT INTO users (id, username, email, password_hash, role, status, created_at, updated_at)
                VALUES (:id, :username, :email, :passwordHash, 'CUSTOMER', 'ACTIVE', :now, :now)
                """)
                .param("id", id)
                .param("username", username)
                .param("email", email)
                .param("passwordHash", passwordHash)
                .param("now", Db.ts(now))
                .update();
    }

    public Optional<User> findById(UUID id) {
        return jdbc.sql("SELECT * FROM users WHERE id = :id").param("id", id).query(UserRepository::map).optional();
    }

    /** Login accepts either the username or the email. */
    public Optional<User> findByLogin(String login) {
        return jdbc.sql("SELECT * FROM users WHERE lower(username) = lower(:login) OR lower(email) = lower(:login)")
                .param("login", login)
                .query(UserRepository::map)
                .optional();
    }

    public Optional<User> findByEmail(String email) {
        return jdbc.sql("SELECT * FROM users WHERE lower(email) = lower(:email)")
                .param("email", email)
                .query(UserRepository::map)
                .optional();
    }

    /** True if somebody has this username, or had it before closing their account. */
    public boolean usernameExists(String username) {
        return isRetired(username)
                || jdbc.sql("SELECT count(*) FROM users WHERE lower(username) = lower(:username)")
                .param("username", username)
                .query(Long.class)
                .single() > 0;
    }

    public boolean isRetired(String username) {
        return jdbc.sql("SELECT count(*) FROM retired_usernames WHERE username_hash = :hash")
                .param("hash", usernameHash(username))
                .query(Long.class)
                .single() > 0;
    }

    /**
     * Erases everything personal and everything that can sign in, and keeps the row: its id is
     * the owner of ledger entries. The old username is retired.
     */
    public void close(User user, String replacementUsername, Instant now) {
        jdbc.sql("""
                UPDATE users SET username = :username, email = :email, password_hash = NULL, totp_secret_enc = NULL,
                                 totp_enabled = FALSE, avatar_key = NULL, status = 'CLOSED', updated_at = :now,
                                 version = version + 1
                WHERE id = :id
                """)
                .param("username", replacementUsername)
                .param("email", replacementUsername + "@deleted.invalid")
                .param("now", Db.ts(now))
                .param("id", user.id())
                .update();
        jdbc.sql("INSERT INTO retired_usernames (username_hash, retired_at) VALUES (:hash, :now) ON CONFLICT DO NOTHING")
                .param("hash", usernameHash(user.username()))
                .param("now", Db.ts(now))
                .update();
    }

    /** Lower case, like the unique index on usernames. */
    private static String usernameHash(String username) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(username.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public void updatePassword(UUID id, String passwordHash, Instant now) {
        jdbc.sql("UPDATE users SET password_hash = :hash, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("hash", passwordHash)
                .param("now", Db.ts(now))
                .param("id", id)
                .update();
    }

    public void setTotpSecret(UUID id, String totpSecretEnc, Instant now) {
        jdbc.sql("UPDATE users SET totp_secret_enc = :secret, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("secret", totpSecretEnc)
                .param("now", Db.ts(now))
                .param("id", id)
                .update();
    }

    public void enableTotp(UUID id, Instant now) {
        jdbc.sql("UPDATE users SET totp_enabled = TRUE, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("now", Db.ts(now))
                .param("id", id)
                .update();
    }

    /**
     * Records that a TOTP code for {@code step} was used, only if that step is newer than the last
     * one used. Returns false for a replay, i.e. the same (or an older) code used again.
     * One atomic statement, so two parallel requests with the same code cannot both succeed.
     */
    public boolean advanceTotpStep(UUID id, long step) {
        return jdbc.sql("UPDATE users SET totp_last_step = :step WHERE id = :id AND totp_last_step < :step")
                .param("step", step)
                .param("id", id)
                .update() == 1;
    }

    public void setAvatarKey(UUID id, String avatarKey, Instant now) {
        jdbc.sql("UPDATE users SET avatar_key = :key, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("key", avatarKey)
                .param("now", Db.ts(now))
                .param("id", id)
                .update();
    }

    private static User map(ResultSet rs, int row) throws SQLException {
        return new User(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("email"),
                rs.getString("password_hash"),
                User.Role.valueOf(rs.getString("role")),
                User.Status.valueOf(rs.getString("status")),
                rs.getString("totp_secret_enc"),
                rs.getBoolean("totp_enabled"),
                rs.getLong("totp_last_step"),
                rs.getString("avatar_key"),
                Db.instant(rs, "created_at"));
    }
}
