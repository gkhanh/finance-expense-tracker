package com.financetracker.notification.email;

import com.financetracker.notification.config.NotificationProperties;
import com.financetracker.notification.recipient.Recipients;
import com.financetracker.notification.recipient.Recipients.Recipient;
import com.financetracker.notification.web.Db;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sends queued emails: the relay of the email outbox.
 *
 * <p>Same shape as banking-core's payout dispatcher: claim due rows in one short statement
 * ({@code FOR UPDATE SKIP LOCKED}, attempts + 1, next attempt pushed back 2^n s, max 10 min),
 * then talk to the slow outside system with no transaction open, then record the result.
 * Delivery is at least once: a crash after the SMTP server accepted the message but before
 * SENT is stored sends it again on the next round.
 */
@Component
public class EmailSender {

    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);
    private static final int BATCH = 50;

    private record Claimed(UUID id, UUID userId, String subject, String body, int attempts) {}

    private final JdbcClient jdbc;
    private final Recipients recipients;
    private final Mailer mailer;
    private final int maxAttempts;
    private final Clock clock;

    public EmailSender(JdbcClient jdbc, Recipients recipients, Mailer mailer, NotificationProperties properties,
                       Clock clock) {
        this.jdbc = jdbc;
        this.recipients = recipients;
        this.mailer = mailer;
        this.maxAttempts = properties.emails().maxAttempts();
        this.clock = clock;
    }

    /** One round; returns how many emails were sent. */
    public int sendDue() {
        Instant now = clock.instant();
        List<Claimed> due = jdbc.sql("""
                        UPDATE emails
                        SET attempts = attempts + 1,
                            next_attempt_at = :now + make_interval(secs => LEAST(600, power(2, attempts)))
                        WHERE id IN (SELECT id FROM emails WHERE status = 'PENDING' AND next_attempt_at <= :now
                                     ORDER BY next_attempt_at LIMIT :limit FOR UPDATE SKIP LOCKED)
                        RETURNING id, user_id, subject, body, attempts
                        """)
                .param("now", Db.ts(now)).param("limit", BATCH)
                .query((rs, n) -> new Claimed(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getString("subject"), rs.getString("body"), rs.getInt("attempts")))
                .list();
        int sent = 0;
        for (Claimed email : due) {
            Optional<Recipient> to = recipients.find(email.userId());
            if (to.isEmpty()) {
                // The banking event overtook UserRegistered (different topics): try again later.
                failed(email, "No email address yet");
                continue;
            }
            try {
                mailer.send(to.get().email(), email.subject(), email.body());
                jdbc.sql("UPDATE emails SET status = 'SENT', sent_at = :now, last_error = NULL WHERE id = :id")
                        .param("now", Db.ts(clock.instant())).param("id", email.id()).update();
                sent++;
            } catch (RuntimeException e) {
                failed(email, e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        return sent;
    }

    private void failed(Claimed email, String error) {
        boolean giveUp = email.attempts() >= maxAttempts;
        if (giveUp) {
            log.error("Email {} failed for good after {} attempts: {}", email.id(), email.attempts(), error);
        }
        jdbc.sql("UPDATE emails SET status = :status, last_error = :error WHERE id = :id")
                .param("status", giveUp ? "FAILED" : "PENDING")
                .param("error", error.length() > 200 ? error.substring(0, 200) : error)
                .param("id", email.id())
                .update();
    }
}
