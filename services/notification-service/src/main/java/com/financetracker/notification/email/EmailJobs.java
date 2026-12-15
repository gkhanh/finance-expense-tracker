package com.financetracker.notification.email;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the email sender; off in tests, which call {@link EmailSender#sendDue()} directly. */
@Component
@ConditionalOnBooleanProperty("notifications.emails.enabled")
class EmailJobs {

    private static final Logger log = LoggerFactory.getLogger(EmailJobs.class);

    private final EmailSender sender;

    EmailJobs(EmailSender sender) {
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${notifications.emails.interval-ms}")
    @SchedulerLock(name = "notification-email-sender", lockAtMostFor = "PT2M")
    void send() {
        try {
            sender.sendDue();
        } catch (RuntimeException e) {
            log.error("Email round failed; the next one retries", e);
        }
    }
}
