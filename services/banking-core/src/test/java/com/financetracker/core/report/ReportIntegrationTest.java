package com.financetracker.core.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ReportIntegrationTest extends IntegrationTestBase {

    private TestCustomer alice;

    @BeforeEach
    void december() {
        clock.set(Instant.parse("2026-12-16T05:00:00Z"));
        alice = newCustomer();
    }

    private void spent(long amount, String category, String date) {
        add("/api/expenses", Map.of("amount", amount, "category", category, "description", "x", "date", date));
    }

    private void earned(long amount, String date) {
        add("/api/revenues", Map.of("amount", amount, "source", "Salary", "date", date));
    }

    private void add(String path, Map<String, Object> body) {
        Response response = api.post(path).bearer(alice.token()).header("Idempotency-Key", newKey()).json(body).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
    }

    private JsonNode report(String name) {
        Response response = api.get("/api/reports/" + name).bearer(alice.token()).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        return response.json();
    }

    @Test
    void theSummaryAddsUpAndComparesWithTheMonthBefore() {
        earned(20_000_000, "2026-11-30");
        earned(25_000_000, "2026-12-01");
        spent(4_000_000, "Rent", "2026-11-01");
        spent(3_000_000, "Rent", "2026-12-01");
        spent(45_001, "Food", "2026-12-16");

        JsonNode summary = report("summary");

        assertThat(summary.path("netBalance").asLong()).isEqualTo(45_000_000 - 7_045_001);
        assertThat(summary.path("month").asString()).isEqualTo("2026-12");
        assertThat(summary.path("monthlyIncome").asLong()).isEqualTo(25_000_000);
        assertThat(summary.path("incomeTrend").asDouble()).isEqualTo(25.0);
        assertThat(summary.path("monthlyExpense").asLong()).isEqualTo(3_045_001);
        assertThat(summary.path("expenseTrend").asDouble()).isBetween(-23.9, -23.8);
    }

    /** More spent than earned is an ordinary month, not an error. */
    @Test
    void theNetBalanceMayBeNegative() {
        spent(500_000, "Food", "2026-12-02");
        assertThat(report("summary").path("netBalance").asLong()).isEqualTo(-500_000);
    }

    @Test
    void withoutRecordsEverythingIsZero() {
        JsonNode summary = report("summary");
        assertThat(summary.path("netBalance").asLong()).isZero();
        assertThat(summary.path("month").asString()).isEqualTo("2026-12");
        assertThat(summary.path("expenseTrend").asDouble()).isZero();
        assertThat(report("trend")).hasSize(6);
        assertThat(report("breakdown")).isEmpty();
    }

    @Test
    void theTrendHasSixMonthsUpToTheLastOneWithRecords() {
        spent(100, "Food", "2026-05-31");
        spent(200, "Food", "2026-06-01");
        spent(300, "Food", "2026-10-31");

        JsonNode trend = report("trend");

        assertThat(trend.valueStream().map(p -> p.path("month").asString()))
                .containsExactly("2026-05", "2026-06", "2026-07", "2026-08", "2026-09", "2026-10");
        assertThat(trend.valueStream().map(p -> p.path("expense").asLong())).containsExactly(100L, 200L, 0L, 0L, 0L, 300L);
        assertThat(trend.valueStream().map(p -> p.path("expenseTrend").asDouble()))
                .containsExactly(100.0, 100.0, -100.0, 0.0, 0.0, 100.0);
        assertThat(report("summary").path("month").asString()).isEqualTo("2026-10");
    }

    @Test
    void categoriesComeLargestFirst() {
        spent(30_000, "Food", "2026-12-01");
        spent(5_000_000, "Rent", "2026-12-01");
        spent(40_000, "Food", "2026-01-01");

        JsonNode breakdown = report("breakdown");

        assertThat(breakdown.valueStream().map(c -> c.path("category").asString() + " " + c.path("amount").asLong()))
                .containsExactly("Rent 5000000", "Food 70000");
    }

    @Test
    void aLaterRecordCountsFromItsDay() {
        spent(10_000, "Food", "2026-12-16");
        spent(5_000_000, "Rent", "2027-01-01");
        assertThat(report("summary").path("netBalance").asLong()).isEqualTo(-10_000);
        assertThat(report("breakdown")).hasSize(1);

        // 18:00 in UTC on New Year's Eve is already New Year in Vietnam.
        clock.set(Instant.parse("2026-12-31T18:00:00Z"));
        String token = com.financetracker.core.support.TestTokens.get()
                .customer(alice.id(), alice.username(), clock.instant());
        alice = new TestCustomer(alice.id(), alice.username(), token);
        assertThat(report("summary").path("netBalance").asLong()).isEqualTo(-5_010_000);
        assertThat(report("summary").path("month").asString()).isEqualTo("2027-01");
    }

    @Test
    void onlyTheCustomersOwnRecordsCount() {
        spent(10_000, "Food", "2026-12-16");
        alice = newCustomer();
        assertThat(report("summary").path("netBalance").asLong()).isZero();
        assertThat(report("breakdown")).isEmpty();
    }
}
