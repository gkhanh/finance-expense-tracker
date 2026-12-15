package com.financetracker.identity.auth.google;

import com.financetracker.identity.web.Db;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Links between our users and accounts at external identity providers. */
@Repository
public class OAuthIdentityRepository {

    public static final String GOOGLE = "google";

    private final JdbcClient jdbc;

    public OAuthIdentityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UUID> findUserId(String provider, String subject) {
        return jdbc.sql("SELECT user_id FROM oauth_identities WHERE provider = :provider AND subject = :subject")
                .param("provider", provider)
                .param("subject", subject)
                .query(UUID.class)
                .optional();
    }

    /** The same Google account can then register again, as a new and empty user. */
    public void unlinkAll(UUID userId) {
        jdbc.sql("DELETE FROM oauth_identities WHERE user_id = :userId").param("userId", userId).update();
    }

    public void link(String provider, String subject, UUID userId, Instant now) {
        jdbc.sql("""
                INSERT INTO oauth_identities (provider, subject, user_id, created_at)
                VALUES (:provider, :subject, :userId, :now)
                """)
                .param("provider", provider)
                .param("subject", subject)
                .param("userId", userId)
                .param("now", Db.ts(now))
                .update();
    }
}
