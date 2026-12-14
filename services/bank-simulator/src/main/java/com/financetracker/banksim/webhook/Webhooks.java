package com.financetracker.banksim.webhook;

import com.financetracker.banksim.config.BankProperties;
import com.financetracker.banksim.config.ChaosSettings;
import com.financetracker.banksim.web.Db;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Webhooks to Finance Tracker, delivered at least once.
 *
 * <p>{@link #enqueue} stores the webhook in the same transaction as the event that caused it
 * (an outbox, like ADR-004), so a crash cannot lose it. {@link #deliverDue} posts due webhooks;
 * anything but a 2xx answer is retried with exponential backoff, 1 s up to 5 minutes.
 *
 * <p>Each request is signed: {@code X-Bank-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret,
 * t + "." + body)>}. Signing the timestamp with the body lets the receiver refuse an old
 * webhook replayed by an attacker.
 */
@Component
public class Webhooks {

    public static final String EVENT_ID_HEADER = "X-Bank-Event-Id";
    public static final String SIGNATURE_HEADER = "X-Bank-Signature";
    private static final Logger log = LoggerFactory.getLogger(Webhooks.class);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;
    private final BankProperties properties;
    private final ChaosSettings chaos;
    private final RestClient http;

    public Webhooks(JdbcClient jdbc, JsonMapper json, Clock clock, BankProperties properties, ChaosSettings chaos) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.properties = properties;
        this.chaos = chaos;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    private record Due(UUID eventId, String payload, int attempts) {}

    /** Stores a webhook; call inside the transaction of the event it reports. */
    public UUID enqueue(String type, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("type", type);
        envelope.put("createdAt", now.toString());
        envelope.put("data", data);
        jdbc.sql("""
                        INSERT INTO webhooks (event_id, type, payload, next_attempt_at, created_at)
                        VALUES (:id, :type, :payload, :now, :now)
                        """)
                .param("id", eventId)
                .param("type", type)
                .param("payload", json.writeValueAsString(envelope))
                .param("now", Db.ts(now))
                .update();
        return eventId;
    }

    /** Sends every due webhook once; no database transaction is held during the HTTP calls. */
    public int deliverDue() {
        List<Due> due = new ArrayList<>(jdbc.sql("""
                        SELECT event_id, payload, attempts FROM webhooks
                        WHERE delivered_at IS NULL AND next_attempt_at <= :now
                        ORDER BY created_at LIMIT 50
                        """)
                .param("now", Db.ts(clock.instant()))
                .query((rs, n) -> new Due(rs.getObject("event_id", UUID.class), rs.getString("payload"), rs.getInt("attempts")))
                .list());
        if (chaos.get().shuffleWebhooks()) {
            Collections.shuffle(due);
        }
        for (Due webhook : due) {
            String error = send(webhook);
            if (error == null && chaos.get().duplicateWebhooks()) {
                send(webhook);   // the same event id twice: the receiver must deduplicate
            }
            record(webhook, error);
        }
        return due.size();
    }

    private String send(Due webhook) {
        try {
            long timestamp = clock.instant().getEpochSecond();
            var response = http.post()
                    .uri(properties.webhook().url())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(EVENT_ID_HEADER, webhook.eventId().toString())
                    .header(SIGNATURE_HEADER, signature(properties.webhook().secret(), timestamp, webhook.payload()))
                    .body(webhook.payload())
                    .retrieve()
                    .onStatus(status -> true, (request, res) -> { })
                    .toBodilessEntity();
            return response.getStatusCode().is2xxSuccessful() ? null : "HTTP " + response.getStatusCode().value();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    private void record(Due webhook, String error) {
        Instant now = clock.instant();
        if (error == null) {
            jdbc.sql("UPDATE webhooks SET delivered_at = :now, attempts = attempts + 1, last_error = NULL WHERE event_id = :id")
                    .param("now", Db.ts(now)).param("id", webhook.eventId()).update();
            return;
        }
        Duration backoff = Duration.ofSeconds(1L << Math.min(webhook.attempts(), 9));
        backoff = backoff.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : backoff;
        log.info("Webhook {} not delivered ({}), retry in {}", webhook.eventId(), error, backoff);
        jdbc.sql("""
                        UPDATE webhooks SET attempts = attempts + 1, next_attempt_at = :next, last_error = :error
                        WHERE event_id = :id
                        """)
                .param("next", Db.ts(now.plus(backoff)))
                .param("error", error)
                .param("id", webhook.eventId())
                .update();
    }

    /** {@code t=<timestamp>,v1=<hex HMAC-SHA256(secret, timestamp + "." + body)>}. */
    public static String signature(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
