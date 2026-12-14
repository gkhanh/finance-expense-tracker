package com.financetracker.identity.audit;

import com.financetracker.identity.web.Db;
import java.time.Clock;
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
        STEP_UP_FAILED
    }
}
