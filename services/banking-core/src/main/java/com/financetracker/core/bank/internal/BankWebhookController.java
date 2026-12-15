package com.financetracker.core.bank.internal;

import com.financetracker.core.bank.BankWebhookHandler;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.shared.web.Db;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /webhooks/bank}: the bank tells us money arrived or a payout finished.
 *
 * <ol>
 *   <li>Signature and timestamp checked over the raw bytes → else 401, nothing stored.</li>
 *   <li>One transaction: insert the event id into the {@code bank_webhooks} inbox
 *       (ON CONFLICT DO NOTHING) and, only if that inserted a row, run the handler. A duplicate
 *       inserts nothing and is answered 200 at once; the effect cannot happen twice.</li>
 *   <li>If the handler throws, everything rolls back, including the inbox row, and we answer
 *       500: the bank retries later and the webhook is processed as if new.</li>
 * </ol>
 */
@RestController
class BankWebhookController {

    static final String EVENT_ID_HEADER = "X-Bank-Event-Id";
    static final String SIGNATURE_HEADER = "X-Bank-Signature";
    private static final Logger log = LoggerFactory.getLogger(BankWebhookController.class);

    private final Map<String, BankWebhookHandler> handlers = new HashMap<>();
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final CoreProperties.Bank config;
    private final Clock clock;

    BankWebhookController(ObjectProvider<BankWebhookHandler> handlers, JdbcClient jdbc, TransactionTemplate transactions,
                          JsonMapper json, CoreProperties properties, Clock clock) {
        handlers.orderedStream().forEach(handler -> handler.types().forEach(type -> this.handlers.put(type, handler)));
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.config = properties.bank();
        this.clock = clock;
    }

    record Ack(String status) {}

    @PostMapping("/webhooks/bank")
    Ack receive(@RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
                @RequestBody byte[] body) {
        Instant now = clock.instant();
        if (!WebhookSignature.isValid(signature, body, config.webhookSecrets(), now, config.webhookTolerance())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_signature", "The webhook signature is not valid.");
        }
        JsonNode event;
        UUID eventId;
        String type;
        try {
            event = json.readTree(body);
            eventId = UUID.fromString(event.path("eventId").asString());
            type = event.path("type").asString();
        } catch (JacksonException | IllegalArgumentException e) {
            // Signed by the bank but unreadable: a retry would not fix it.
            log.error("Unreadable bank webhook: {}", new String(body, StandardCharsets.UTF_8));
            return new Ack("ignored");
        }
        return transactions.execute(tx -> {
            int inserted = jdbc.sql("""
                            INSERT INTO bank_webhooks (event_id, type, payload, received_at)
                            VALUES (:id, :type, :payload, :now) ON CONFLICT (event_id) DO NOTHING
                            """)
                    .param("id", eventId)
                    .param("type", type)
                    .param("payload", new String(body, StandardCharsets.UTF_8))
                    .param("now", Db.ts(now))
                    .update();
            if (inserted == 0) {
                log.info("Duplicate bank webhook {} ({}) skipped", eventId, type);
                return new Ack("duplicate");
            }
            BankWebhookHandler handler = handlers.get(type);
            if (handler == null) {
                // Tolerant reader: a new event type must not break us. It is kept in the inbox.
                log.warn("Bank webhook type {} has no handler; stored only", type);
                return new Ack("stored");
            }
            handler.handle(type, event.path("data"));
            return new Ack("processed");
        });
    }
}
