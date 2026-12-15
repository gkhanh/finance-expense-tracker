package com.financetracker.notification.feed;

import com.financetracker.notification.web.Db;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The in-app feed and, for each entry, its email in the email outbox. */
@Repository
public class Notifications {

    public record Notification(UUID id, String kind, String title, String body, Instant createdAt, Instant readAt) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    public Notifications(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Stores the notification and queues its email, in the caller's transaction (the consumer's,
     * together with processed_events). {@code UNIQUE (event_id, user_id)} makes a second call for
     * the same event and user a no-op even if processed_events were bypassed.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(UUID userId, UUID eventId, String kind, String title, String body) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        int inserted = jdbc.sql("""
                        INSERT INTO notifications (id, user_id, event_id, kind, title, body, created_at)
                        VALUES (:id, :user, :event, :kind, :title, :body, :now)
                        ON CONFLICT (event_id, user_id) DO NOTHING
                        """)
                .param("id", id).param("user", userId).param("event", eventId).param("kind", kind)
                .param("title", title).param("body", body).param("now", Db.ts(now))
                .update();
        if (inserted == 0) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO emails (id, notification_id, user_id, subject, body, status, next_attempt_at, created_at)
                        VALUES (:id, :notification, :user, :subject, :body, 'PENDING', :now, :now)
                        """)
                .param("id", UUID.randomUUID()).param("notification", id).param("user", userId)
                .param("subject", title).param("body", body + "\n\n— Finance Tracker").param("now", Db.ts(now))
                .update();
    }

    /** Newest first; {@code before} is the (created_at, id) of the last entry already shown. */
    public List<Notification> feed(UUID userId, Instant beforeTime, UUID beforeId, int limit) {
        String keyset = beforeTime == null ? "" : "AND (created_at, id) < (:time, :id)";
        var spec = jdbc.sql("SELECT * FROM notifications WHERE user_id = :user " + keyset
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("user", userId).param("limit", limit);
        if (beforeTime != null) {
            spec = spec.param("time", Db.ts(beforeTime)).param("id", beforeId);
        }
        return spec.query(Notifications::map).list();
    }

    public long unreadCount(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM notifications WHERE user_id = :user AND read_at IS NULL")
                .param("user", userId).query(Long.class).single();
    }

    /** @return false if the user has no such notification (someone else's id is "not found") */
    public boolean markRead(UUID userId, UUID id) {
        int matched = jdbc.sql("""
                        UPDATE notifications SET read_at = COALESCE(read_at, :now) WHERE id = :id AND user_id = :user
                        """)
                .param("now", Db.ts(clock.instant())).param("id", id).param("user", userId)
                .update();
        return matched == 1;
    }

    public void markAllRead(UUID userId) {
        jdbc.sql("UPDATE notifications SET read_at = :now WHERE user_id = :user AND read_at IS NULL")
                .param("now", Db.ts(clock.instant())).param("user", userId).update();
    }

    /** The whole feed and its emails, also those not sent yet. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAll(UUID userId) {
        jdbc.sql("DELETE FROM emails WHERE user_id = :user").param("user", userId).update();
        jdbc.sql("DELETE FROM notifications WHERE user_id = :user").param("user", userId).update();
    }

    private static Notification map(ResultSet rs, int n) throws SQLException {
        return new Notification(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("title"),
                rs.getString("body"), Db.instant(rs, "created_at"), Db.instant(rs, "read_at"));
    }
}
