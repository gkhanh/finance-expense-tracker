package com.financetracker.core.backoffice.internal;

import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.Db;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Who did what in the back office. Append-only (database triggers). */
@Repository
public class AdminActions {

    public enum Action { RECON_RUN, ISSUE_RESOLVED, CUSTOMER_FROZEN, CUSTOMER_UNFROZEN }

    public record AdminAction(UUID id, String adminUsername, String action, String target, String details,
                              Instant createdAt) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    public AdminActions(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Joins the caller's transaction, so there is no change without its record. */
    void record(CurrentUser admin, Action action, String target, String details) {
        jdbc.sql("""
                        INSERT INTO admin_actions (id, admin_id, admin_username, action, target, details, created_at)
                        VALUES (:id, :admin, :username, :action, :target, :details, :now)
                        """)
                .param("id", UUID.randomUUID())
                .param("admin", admin.id())
                .param("username", admin.username())
                .param("action", action.name())
                .param("target", target)
                .param("details", details)
                .param("now", Db.ts(clock.instant()))
                .update();
    }

    public List<AdminAction> recent(int limit) {
        return jdbc.sql("SELECT * FROM admin_actions ORDER BY created_at DESC, id LIMIT :limit")
                .param("limit", limit)
                .query((rs, n) -> new AdminAction(rs.getObject("id", UUID.class), rs.getString("admin_username"),
                        rs.getString("action"), rs.getString("target"), rs.getString("details"),
                        Db.instant(rs, "created_at")))
                .list();
    }
}
