package com.financetracker.notification.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The standard envelope every Finance Tracker event is wrapped in by the producer's outbox:
 * {@code {eventId, eventType, occurredAt, payload}}, with {@code eventId} and {@code eventType}
 * also in Kafka headers.
 *
 * <p>Consumers read it as a <b>tolerant reader</b>: they pick the fields they need from the
 * payload and ignore everything else, so a producer can add fields without breaking anyone.
 * There is deliberately no shared event library between services (see docs/design/M2.md).
 */
public record EventEnvelope(UUID eventId, String eventType, Instant occurredAt, JsonNode payload) {

    public static EventEnvelope parse(ConsumerRecord<String, String> record, JsonMapper json) {
        if (record.value() == null) {
            throw new MalformedEventException("Empty message at " + position(record));
        }
        JsonNode root;
        try {
            root = json.readTree(record.value());
        } catch (JacksonException e) {
            throw new MalformedEventException("Message is not JSON at " + position(record), e);
        }
        String id = header(record, "eventId");
        if (id == null) {
            id = root.path("eventId").asString();
        }
        String type = header(record, "eventType");
        if (type == null) {
            type = root.path("eventType").asString();
        }
        JsonNode payload = root.path("payload");
        if (type == null || type.isBlank() || !payload.isObject()) {
            throw new MalformedEventException("Event without type or payload at " + position(record));
        }
        try {
            String occurred = root.path("occurredAt").asString();
            return new EventEnvelope(UUID.fromString(id), type,
                    occurred.isBlank() ? null : Instant.parse(occurred), payload);
        } catch (RuntimeException e) {
            throw new MalformedEventException("Invalid event id or time at " + position(record), e);
        }
    }

    /** A required text field of the payload. */
    public String text(String field) {
        String value = payload.path(field).asString();
        if (value == null || value.isBlank()) {
            throw new MalformedEventException(eventType + " " + eventId + " has no '" + field + "'");
        }
        return value;
    }

    public UUID uuid(String field) {
        try {
            return UUID.fromString(text(field));
        } catch (IllegalArgumentException e) {
            throw new MalformedEventException(eventType + " " + eventId + " has an invalid '" + field + "'", e);
        }
    }

    public Instant instant(String field) {
        try {
            return Instant.parse(text(field));
        } catch (RuntimeException e) {
            throw new MalformedEventException(eventType + " " + eventId + " has an invalid '" + field + "'", e);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static String position(ConsumerRecord<String, String> record) {
        return record.topic() + "-" + record.partition() + "@" + record.offset();
    }
}
