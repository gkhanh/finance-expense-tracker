package com.financetracker.identity.audit;

import com.financetracker.identity.web.Db;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Append-only record of security events (logins, failed codes, token theft, resets).
 *
 * <p>Writes use the caller's transaction if there is one, otherwise auto-commit. Failure paths
 * (wrong password, wrong code) deliberately run <em>outside</em> any transaction, so the audit row
 * is kept even though the request fails.
 */
@Component
public class AuditLog {

    private final JdbcClient jdbc;
    private final Clock clock;

    public AuditLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void record(UUID userId, AuditEvent event, String ip, String details) {
        jdbc.sql("""
                INSERT INTO audit_log (user_id, event, ip, details, created_at)
                VALUES (:userId, :event, :ip, :details, :createdAt)
                """)
                .param("userId", userId)
                .param("event", event.name())
                .param("ip", ip)
                .param("details", details)
                .param("createdAt", Db.ts(clock.instant()))
                .update();
    }

    /** @param username as it is now; null for events without a known user (a login with an unknown name) */
    public record Entry(long id, String username, String event, String ip, String details, Instant createdAt) {}

    /**
     * Newest first.
     *
     * @param username only this user's events, or null for everyone's
     * @param before   the id of the last entry of the previous page, or null for the first page
     */
    public List<Entry> entries(String username, Long before, int limit) {
        return jdbc.sql("""
                SELECT a.id, u.username, a.event, a.ip, a.details, a.created_at
                FROM audit_log a LEFT JOIN users u ON u.id = a.user_id
                WHERE (CAST(:username AS VARCHAR) IS NULL OR lower(u.username) = lower(:username))
                  AND (CAST(:before AS BIGINT) IS NULL OR a.id < :before)
                ORDER BY a.id DESC LIMIT :limit
                """)
                .param("username", username, Types.VARCHAR)
                .param("before", before, Types.BIGINT)
                .param("limit", limit)
                .query((rs, n) -> new Entry(rs.getLong("id"), rs.getString("username"), rs.getString("event"),
                        rs.getString("ip"), rs.getString("details"), Db.instant(rs, "created_at")))
                .list();
    }

    public enum AuditEvent {
        REGISTERED,
        LOGIN_PASSWORD_FAILED,
        LOGIN_PASSWORD_OK,
        GOOGLE_LOGIN_OK,
        GOOGLE_ACCOUNT_LINKED,
        MFA_FAILED,
        MFA_OK,
        TOTP_ENABLED,
        TOKEN_REFRESHED,
        TOKEN_REUSE_DETECTED,
        LOGOUT,
        PASSWORD_RESET_REQUESTED,
        PASSWORD_RESET_FAILED,
        PASSWORD_RESET,
        AVATAR_CHANGED,
        STEP_UP_OK,
        STEP_UP_FAILED,
        ACCOUNT_CLOSED
    }
}
