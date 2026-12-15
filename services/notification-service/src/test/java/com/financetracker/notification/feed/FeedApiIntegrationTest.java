package com.financetracker.notification.feed;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.notification.support.IntegrationTestBase;
import com.financetracker.notification.support.TestApi.Response;
import com.financetracker.notification.support.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class FeedApiIntegrationTest extends IntegrationTestBase {

    @Autowired
    Notifications notifications;

    @Autowired
    TransactionTemplate transactions;

    private String token(UUID user) {
        return TestTokens.get().customer(user, "user", clock.instant());
    }

    private void add(UUID user, String title) {
        transactions.executeWithoutResult(tx -> notifications.add(user, UUID.randomUUID(), "TEST", title, "Body"));
        clock.advance(Duration.ofSeconds(1));
    }

    @Test
    void theFeedIsNewestFirstWithAnUnreadCountAndPages() {
        UUID user = UUID.randomUUID();
        for (int i = 1; i <= 5; i++) {
            add(user, "n" + i);
        }

        Response first = api.get("/api/notifications?limit=3").bearer(token(user)).send();
        assertThat(first.status()).as(first.toString()).isEqualTo(200);
        List<String> titles = new ArrayList<>();
        first.json().path("items").forEach(item -> titles.add(item.path("title").asString()));
        assertThat(first.json().path("unreadCount").asLong()).isEqualTo(5);

        Response second = api.get("/api/notifications?limit=3&cursor=" + first.field("nextCursor")).bearer(token(user)).send();
        second.json().path("items").forEach(item -> titles.add(item.path("title").asString()));

        assertThat(titles).containsExactly("n5", "n4", "n3", "n2", "n1");
        assertThat(second.json().path("nextCursor").isNull()).isTrue();
    }

    @Test
    void markingAsReadIsIdempotentAndOwnerOnly() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        add(owner, "mine");
        String id = api.get("/api/notifications").bearer(token(owner)).send().json().path("items").get(0).path("id").asString();

        assertThat(api.put("/api/notifications/" + id + "/read").bearer(token(stranger)).send().status()).isEqualTo(404);
        assertThat(api.put("/api/notifications/" + id + "/read").bearer(token(owner)).send().status()).isEqualTo(204);
        assertThat(api.put("/api/notifications/" + id + "/read").bearer(token(owner)).send().status()).isEqualTo(204);

        assertThat(api.get("/api/notifications").bearer(token(owner)).send().json().path("unreadCount").asLong()).isZero();
        assertThat(api.get("/api/notifications").bearer(token(stranger)).send().json().path("items")).isEmpty();
    }

    @Test
    void markAllAsRead() {
        UUID user = UUID.randomUUID();
        add(user, "a");
        add(user, "b");

        assertThat(api.put("/api/notifications/read-all").bearer(token(user)).send().status()).isEqualTo(204);

        assertThat(api.get("/api/notifications").bearer(token(user)).send().json().path("unreadCount").asLong()).isZero();
    }

    @Test
    void theFeedNeedsAValidToken() {
        assertThat(api.get("/api/notifications").send().status()).isEqualTo(401);
        UUID user = UUID.randomUUID();
        String forged = TestTokens.get().signedWithOtherKey(user, "user", clock.instant());
        assertThat(api.get("/api/notifications").bearer(forged).send().status()).isEqualTo(401);
    }
}
