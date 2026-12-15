package com.financetracker.notification.recipient;

import com.financetracker.notification.web.Db;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Where to send a user's emails: a local copy of identity's users, kept from UserRegistered
 * events. Local, so sending an email never needs a call to identity-service.
 */
@Repository
public class Recipients {

    public record Recipient(UUID userId, String username, String email) {}

    private final JdbcClient jdbc;

    public Recipients(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(UUID userId, String username, String email, Instant now) {
        jdbc.sql("""
                        INSERT INTO recipients (user_id, username, email, updated_at)
                        VALUES (:id, :username, :email, :now)
                        ON CONFLICT (user_id) DO UPDATE SET username = EXCLUDED.username, email = EXCLUDED.email,
                                                            updated_at = EXCLUDED.updated_at
                        """)
                .param("id", userId).param("username", username).param("email", email).param("now", Db.ts(now))
                .update();
    }

    public void delete(UUID userId) {
        jdbc.sql("DELETE FROM recipients WHERE user_id = :id").param("id", userId).update();
    }

    public Optional<Recipient> find(UUID userId) {
        return jdbc.sql("SELECT user_id, username, email FROM recipients WHERE user_id = :id")
                .param("id", userId)
                .query((rs, n) -> new Recipient(rs.getObject("user_id", UUID.class), rs.getString("username"),
                        rs.getString("email")))
                .optional();
    }
}
