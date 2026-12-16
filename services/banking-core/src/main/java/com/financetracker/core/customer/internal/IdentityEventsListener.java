package com.financetracker.core.customer.internal;

import com.financetracker.core.customer.CustomerClosed;
import com.financetracker.core.shared.messaging.EventEnvelope;
import com.financetracker.core.shared.messaging.ProcessedEvents;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code identity.events}. Each message is handled in one database transaction:
 * record the event id, then apply the effect. Kafka's offset is committed only after that
 * transaction commits ({@code ack-mode: record}), so a crash in between redelivers the message
 * and {@link ProcessedEvents} turns the redelivery into a no-op.
 *
 * <p>Errors: the shared error handler retries with backoff and then sends the message to
 * {@code identity.events.dlq}; malformed messages go there at once.
 */
@Component
class IdentityEventsListener {

    static final String TOPIC = "identity.events";
    private static final Logger log = LoggerFactory.getLogger(IdentityEventsListener.class);

    private final ProcessedEvents processedEvents;
    private final CustomerOnboarding onboarding;
    private final CustomerRepository customers;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final ApplicationEventPublisher publisher;

    IdentityEventsListener(ProcessedEvents processedEvents, CustomerOnboarding onboarding,
                           CustomerRepository customers, TransactionTemplate transactions, JsonMapper json,
                           ApplicationEventPublisher publisher) {
        this.processedEvents = processedEvents;
        this.onboarding = onboarding;
        this.customers = customers;
        this.transactions = transactions;
        this.json = json;
        this.publisher = publisher;
    }

    @KafkaListener(topics = TOPIC, groupId = "${spring.kafka.consumer.group-id:banking-core}")
    void onMessage(ConsumerRecord<String, String> record) {
        EventEnvelope event = EventEnvelope.parse(record, json);
        transactions.executeWithoutResult(tx -> {
            if (!processedEvents.markProcessed(event.eventId(), TOPIC, event.eventType())) {
                log.info("Skipping duplicate {} {}", event.eventType(), event.eventId());
                return;
            }
            switch (event.eventType()) {
                case "UserRegistered" -> onboarding.onboard(
                        event.uuid("userId"), event.text("username"), event.instant("registeredAt"));
                // Last step of closing an account: forget the name. The wallet and its postings stay,
                // under the user id only: financial records must be kept. Their own notes are not.
                case "UserClosed" -> {
                    customers.rename(event.uuid("userId"), event.text("username"));
                    publisher.publishEvent(new CustomerClosed(event.uuid("userId")));
                }
                // Tolerant reader: events we do not need (yet) are recorded and ignored.
                default -> log.debug("Ignoring {} {}", event.eventType(), event.eventId());
            }
        });
        log.info("Handled {} {}", event.eventType(), event.eventId());
    }
}
