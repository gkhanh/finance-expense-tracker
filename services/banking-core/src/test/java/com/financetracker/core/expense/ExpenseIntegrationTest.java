package com.financetracker.core.expense;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExpenseIntegrationTest extends IntegrationTestBase {

    private static final Map<String, Object> FIRST = Map.of(
            "amount", 45_000L, "category", "Food", "description", "Bún bò", "date", "2026-12-10");

    private Response add(TestCustomer customer, String key, Map<String, Object> body) {
        return api.post("/api/expenses").bearer(customer.token()).header("Idempotency-Key", key).json(body).send();
    }

    private String added(TestCustomer customer, Map<String, Object> body) {
        Response response = add(customer, newKey(), body);
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
        return response.field("id");
    }

    private static Map<String, Object> with(String field, Object value) {
        Map<String, Object> body = new LinkedHashMap<>(FIRST);
        body.put(field, value);
        return body;
    }

    private List<String> ids(TestCustomer customer, String query) {
        Response response = api.get("/api/expenses" + query).bearer(customer.token()).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        response.json().path("items").forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }

    @Test
    void itIsAddedChangedAndDeleted() {
        TestCustomer alice = newCustomer();

        String id = added(alice, FIRST);
        Response saved = api.get("/api/expenses/" + id).bearer(alice.token()).send();
        assertThat(saved.json().path("amount").asLong()).isEqualTo(FIRST.get("amount"));
        assertThat(saved.field("currency")).isEqualTo("VND");
        assertThat(saved.field("description")).isEqualTo(FIRST.get("description"));
        assertThat(saved.field("date")).isEqualTo("2026-12-10");

        Response changed = api.put("/api/expenses/" + id).bearer(alice.token()).json(with("amount", 70_000)).send();
        assertThat(changed.status()).as(changed.toString()).isEqualTo(200);
        assertThat(api.get("/api/expenses/" + id).bearer(alice.token()).send().json().path("amount").asLong())
                .isEqualTo(70_000);

        assertThat(api.delete("/api/expenses/" + id).bearer(alice.token()).send().status()).isEqualTo(204);
        assertThat(ids(alice, "")).isEmpty();
        assertThat(api.delete("/api/expenses/" + id).bearer(alice.token()).send().field("code"))
                .isEqualTo("expense_not_found");
    }

    @Test
    void nobodyReachesSomebodyElsesRecord() {
        TestCustomer alice = newCustomer();
        TestCustomer mallory = newCustomer();
        String id = added(alice, FIRST);

        assertThat(api.get("/api/expenses/" + id).bearer(mallory.token()).send().status()).isEqualTo(404);
        assertThat(api.put("/api/expenses/" + id).bearer(mallory.token()).json(with("amount", 1)).send().status())
                .isEqualTo(404);
        assertThat(api.delete("/api/expenses/" + id).bearer(mallory.token()).send().status()).isEqualTo(404);

        assertThat(ids(mallory, "")).isEmpty();
        assertThat(api.get("/api/expenses/" + id).bearer(alice.token()).send().json().path("amount").asLong())
                .isEqualTo(FIRST.get("amount"));
    }

    /** v1 saved whatever id came with a new record, and so replaced the record of somebody else. */
    @Test
    void anIdSentAlongIsIgnored() {
        TestCustomer alice = newCustomer();
        TestCustomer mallory = newCustomer();
        String id = added(alice, FIRST);

        Map<String, Object> body = with("amount", 1);
        body.put("id", id);
        body.put("userId", alice.id().toString());

        assertThat(added(mallory, body)).isNotEqualTo(id);
        assertThat(ids(alice, "")).containsExactly(id);
        assertThat(api.get("/api/expenses/" + id).bearer(alice.token()).send().json().path("amount").asLong())
                .isEqualTo(FIRST.get("amount"));
    }

    @Test
    void aDoubleClickAddsItOnce() throws Exception {
        TestCustomer alice = newCustomer();
        String key = newKey();
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            List<Future<Response>> clicks = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                clicks.add(pool.submit(() -> add(alice, key, FIRST)));
            }
            for (Future<Response> click : clicks) {
                assertThat(click.get().status()).isEqualTo(201);
            }
        }
        assertThat(ids(alice, "")).hasSize(1);
        assertThat(add(alice, key, with("amount", 1)).status()).isEqualTo(422);
        assertThat(api.post("/api/expenses").bearer(alice.token()).json(FIRST).send().field("code"))
                .isEqualTo("idempotency_key_required");
    }

    @Test
    void theNewestDayComesFirstPageByPage() {
        TestCustomer alice = newCustomer();
        String old = added(alice, with("date", "2026-11-30"));
        String today = added(alice, with("date", "2026-12-15"));
        clock.advance(java.time.Duration.ofSeconds(1));
        String laterToday = added(alice, with("date", "2026-12-15"));

        assertThat(ids(alice, "")).containsExactly(laterToday, today, old);
        assertThat(ids(alice, "?limit=2")).containsExactly(laterToday, today);
        assertThat(api.get("/api/expenses?limit=2").bearer(alice.token()).send().json().path("hasMore").asBoolean()).isTrue();
        assertThat(ids(alice, "?limit=2&offset=2")).containsExactly(old);
        assertThat(api.get("/api/expenses?limit=2&offset=2").bearer(alice.token()).send().json().path("hasMore").asBoolean())
                .isFalse();
        assertThat(api.get("/api/expenses?limit=101").bearer(alice.token()).send().field("code")).isEqualTo("invalid_page");
    }

    @ParameterizedTest
    @CsvSource({"amount, 0", "amount, -5", "amount, 1000000000001", "description, ''", "date, 20226-01-01",
            "date, 1066-10-14", "date, ", "category, ''"})
    void nonsenseIsRefused(String field, String value) {
        TestCustomer alice = newCustomer();
        Object typed = field.equals("amount") ? Long.valueOf(value) : value;
        assertThat(add(alice, newKey(), with(field, typed)).status()).isEqualTo(400);
        assertThat(ids(alice, "")).isEmpty();
    }

    /** It must work before the wallet exists, which is opened by an event and may be late. */
    @Test
    void itNeedsNoWallet() {
        UUID id = UUID.randomUUID();
        String token = com.financetracker.core.support.TestTokens.get().customer(id, unique("new"), clock.instant());
        added(new TestCustomer(id, "new", token), FIRST);
    }

    @Test
    void itNeedsAToken() {
        assertThat(api.get("/api/expenses").send().status()).isEqualTo(401);
    }
}
