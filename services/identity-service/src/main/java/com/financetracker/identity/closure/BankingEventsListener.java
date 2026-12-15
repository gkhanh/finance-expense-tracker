package com.financetracker.identity.closure;

import com.financetracker.identity.avatar.AvatarStore;
import com.financetracker.identity.config.MessagingConfig;
import com.financetracker.identity.messaging.EventEnvelope;
import com.financetracker.identity.messaging.ProcessedEvents;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Waits for {@code AccountClosed} on {@code banking.events}. Identity does not decide whether an
 * account may be closed, because it knows no balances: it hears about it when it is done.
 */
@Component
class BankingEventsListener {

    private static final Logger log = LoggerFactory.getLogger(BankingEventsListener.class);

    private final ProcessedEvents processedEvents;
    private final AccountClosure closure;
    private final AvatarStore avatars;
    private final TransactionTemplate transactions;
    private final JsonMapper json;

    BankingEventsListener(ProcessedEvents processedEvents, AccountClosure closure, AvatarStore avatars,
                          TransactionTemplate transactions, JsonMapper json) {
        this.processedEvents = processedEvents;
        this.closure = closure;
        this.avatars = avatars;
        this.transactions = transactions;
        this.json = json;
    }

    @KafkaListener(topics = MessagingConfig.BANKING_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
    void onMessage(ConsumerRecord<String, String> record) {
        EventEnvelope event = EventEnvelope.parse(record, json);
        if (!event.eventType().equals("AccountClosed")) {
            // Transfers and deposits, the bulk of this topic: not even worth a processed_events row.
            return;
        }
        Optional<String> avatar = transactions.execute(tx -> {
            if (!processedEvents.markProcessed(event.eventId(), record.topic(), event.eventType())) {
                log.info("Skipping duplicate {} {}", event.eventType(), event.eventId());
                return Optional.<String>empty();
            }
            return closure.close(event.uuid("userId"));
        });
        log.info("Handled {} {}", event.eventType(), event.eventId());
        // After the commit: a file cannot be rolled back. If this fails, a file nobody can find by
        // user remains, which is logged and not worth failing the event for.
        avatar.ifPresent(key -> {
            try {
                avatars.delete(key);
            } catch (RuntimeException e) {
                log.warn("Could not delete avatar {} of a closed account: {}", key, e.toString());
            }
        });
    }
}
