package com.financetracker.notification.messaging;

import com.financetracker.notification.feed.Notifications;
import com.financetracker.notification.recipient.Recipients;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes identity and banking events. Each record is one transaction: mark the event
 * processed, then write the effect (recipient, or notifications plus their queued emails). The
 * offset is committed after it ({@code ack-mode: record}), so a crash redelivers the record and
 * {@link ProcessedEvents} makes the second delivery a no-op. No email is sent here.
 */
@Component
class EventsListener {

    private static final Logger log = LoggerFactory.getLogger(EventsListener.class);

    private final ProcessedEvents processedEvents;
    private final Recipients recipients;
    private final Notifications notifications;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final Clock clock;

    EventsListener(ProcessedEvents processedEvents, Recipients recipients, Notifications notifications,
                   TransactionTemplate transactions, JsonMapper json, Clock clock) {
        this.processedEvents = processedEvents;
        this.recipients = recipients;
        this.notifications = notifications;
        this.transactions = transactions;
        this.json = json;
        this.clock = clock;
    }

    @KafkaListener(topics = MessagingConfig.IDENTITY_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
    void onIdentityEvent(ConsumerRecord<String, String> record) {
        EventEnvelope event = EventEnvelope.parse(record, json);
        handle(MessagingConfig.IDENTITY_EVENTS, event, () -> {
            switch (event.eventType()) {
                case "UserRegistered" -> recipients.upsert(event.uuid("userId"), event.text("username"),
                        event.text("email"), clock.instant());
                case "UserClosed" -> {
                    // Their feed names other customers too, and nobody can read it any more.
                    notifications.deleteAll(event.uuid("userId"));
                    recipients.delete(event.uuid("userId"));
                }
                default -> log.debug("Ignoring {} {}", event.eventType(), event.eventId());
            }
        });
    }

    @KafkaListener(topics = MessagingConfig.BANKING_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
    void onBankingEvent(ConsumerRecord<String, String> record) {
        EventEnvelope event = EventEnvelope.parse(record, json);
        handle(MessagingConfig.BANKING_EVENTS, event, () -> {
            UUID id = event.eventId();
            switch (event.eventType()) {
                case "TransferCompleted" -> {
                    String amount = vnd(event, "amount");
                    notifications.add(event.uuid("senderId"), id, "TRANSFER_SENT",
                            "You sent " + amount, "You sent " + amount + " to @" + event.text("recipientUsername") + ".");
                    notifications.add(event.uuid("recipientId"), id, "TRANSFER_RECEIVED",
                            "You received " + amount, "@" + event.text("senderUsername") + " sent you " + amount + ".");
                }
                case "DepositReceived" -> notifications.add(event.uuid("userId"), id, "DEPOSIT_RECEIVED",
                        "Money received: " + vnd(event, "amount"),
                        vnd(event, "amount") + " from " + event.text("senderName") + " arrived in your wallet.");
                case "WithdrawalCompleted" -> notifications.add(event.uuid("userId"), id, "WITHDRAWAL_COMPLETED",
                        "Withdrawal paid out: " + vnd(event, "amount"),
                        "Your withdrawal of " + vnd(event, "amount") + " was paid out to your bank account.");
                case "WithdrawalFailed" -> notifications.add(event.uuid("userId"), id, "WITHDRAWAL_FAILED",
                        "Withdrawal failed: " + vnd(event, "amount"),
                        "Your withdrawal of " + vnd(event, "amount") + " could not be paid out ("
                                + event.text("reason") + "). The money is back in your wallet.");
                // Tolerant reader: other events (WithdrawalRequested, new types) are not notified.
                default -> log.debug("No notification for {} {}", event.eventType(), id);
            }
        });
    }

    private void handle(String topic, EventEnvelope event, Runnable effect) {
        transactions.executeWithoutResult(tx -> {
            if (!processedEvents.markProcessed(event.eventId(), topic, event.eventType())) {
                log.info("Skipping duplicate {} {}", event.eventType(), event.eventId());
                return;
            }
            effect.run();
        });
        log.info("Handled {} {}", event.eventType(), event.eventId());
    }

    /** 1234567 → "1.234.567 ₫" (Vietnamese grouping). Formatting only: no arithmetic on money. */
    private static String vnd(EventEnvelope event, String field) {
        if (!event.payload().path(field).canConvertToLong()) {
            throw new MalformedEventException(event.eventType() + " " + event.eventId() + " has no '" + field + "'");
        }
        DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.GERMANY));
        return format.format(event.payload().path(field).asLong()) + " ₫";
    }
}
