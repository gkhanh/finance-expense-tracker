package com.financetracker.notification.email;

import com.financetracker.notification.config.NotificationProperties;
import com.financetracker.notification.recipient.Recipients;
import com.financetracker.notification.recipient.Recipients.Recipient;
import com.financetracker.notification.web.Db;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 *
 * <p>Sending is mostly waiting for the mail server, so a batch is sent {@value #PARALLEL} at a time.
 * One after the other, a batch against a server that times out would also outlive the job's lock.
 */
@Component
public class EmailSender {

    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);
    private static final int BATCH = 50;
    private static final int PARALLEL = 10;
    /** Plus one slow batch, this must stay below the lock time in {@link EmailJobs}. */
    private static final Duration MAX_RUN = Duration.ofSeconds(30);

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

    /** Batches until nothing is due. With one batch per run, the interval would limit the throughput. */
    public void sendAllDue() {
        Instant stop = clock.instant().plus(MAX_RUN);
        while (sendDue() == BATCH && clock.instant().isBefore(stop)) {
            // the next batch
        }
    }

    /** One batch; returns how many emails were tried. */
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
        try (ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, Thread.ofVirtual().factory())) {
            due.forEach(email -> pool.execute(() -> send(email)));
        }   // close() waits for all of them
        return due.size();
    }

    private void send(Claimed email) {
        try {
            Optional<Recipient> to = recipients.find(email.userId());
            if (to.isEmpty()) {
                // The banking event overtook UserRegistered (different topics): try again later.
                failed(email, "No email address yet");
                return;
            }
            mailer.send(to.get().email(), email.subject(), email.body());
            jdbc.sql("UPDATE emails SET status = 'SENT', sent_at = :now, last_error = NULL WHERE id = :id")
                    .param("now", Db.ts(clock.instant())).param("id", email.id()).update();
        } catch (RuntimeException e) {
            failed(email, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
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
