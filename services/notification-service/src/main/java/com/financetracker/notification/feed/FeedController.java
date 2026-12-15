package com.financetracker.notification.feed;

import com.financetracker.notification.feed.Notifications.Notification;
import com.financetracker.notification.web.ApiException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in user's feed. Marking as read is a PUT: setting read_at twice has the same
 * effect as once, so it is idempotent without an Idempotency-Key (docs/design/M4.md).
 */
@RestController
class FeedController {

    private final Notifications notifications;

    FeedController(Notifications notifications) {
        this.notifications = notifications;
    }

    record FeedPage(List<Notification> items, long unreadCount, String nextCursor) {}

    @GetMapping("/api/notifications")
    FeedPage feed(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "20") int limit,
                  @RequestParam(required = false) String cursor) {
        UUID user = UUID.fromString(jwt.getSubject());
        int size = Math.clamp(limit, 1, 50);
        Instant beforeTime = null;
        UUID beforeId = null;
        if (cursor != null && !cursor.isBlank()) {
            String[] parts = cursor.split("_", 2);
            try {
                beforeTime = Instant.EPOCH.plus(Long.parseLong(parts[0]), ChronoUnit.MICROS);
                beforeId = UUID.fromString(parts[1]);
            } catch (RuntimeException e) {
                throw ApiException.badRequest("invalid_cursor", "The cursor is not valid.");
            }
        }
        List<Notification> items = notifications.feed(user, beforeTime, beforeId, size + 1);
        String next = null;
        if (items.size() > size) {
            items = items.subList(0, size);
            Notification last = items.getLast();
            next = ChronoUnit.MICROS.between(Instant.EPOCH, last.createdAt()) + "_" + last.id();
        }
        return new FeedPage(List.copyOf(items), notifications.unreadCount(user), next);
    }

    @PutMapping("/api/notifications/{id}/read")
    ResponseEntity<Void> markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        if (!notifications.markRead(UUID.fromString(jwt.getSubject()), id)) {
            throw ApiException.notFound("notification_not_found", "Notification not found.");
        }
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/api/notifications/read-all")
    ResponseEntity<Void> markAllRead(@AuthenticationPrincipal Jwt jwt) {
        notifications.markAllRead(UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().build();
    }
}
