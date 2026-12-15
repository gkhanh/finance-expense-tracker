package com.financetracker.core.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.support.FakeBank;
import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import com.financetracker.core.support.TestTokens;
import com.financetracker.core.withdrawal.internal.PayoutDispatcher;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class BackOfficeIntegrationTest extends IntegrationTestBase {

    @Autowired
    PayoutDispatcher dispatcher;

    private String staff(String role, String username) {
        return TestTokens.get().withRoles(UUID.randomUUID(), username, clock.instant(), List.of(role));
    }

    private String admin() {
        return staff("ADMIN", "admin_ann");
    }

    private Response setStatus(String token, TestCustomer customer, String status) {
        return api.put("/api/admin/customers/" + customer.id() + "/status").bearer(token)
                .json(Map.of("status", status, "reason", "Reported as stolen")).send();
    }

    private List<JsonNode> actionsOn(String target) {
        Response response = api.get("/api/admin/actions").bearer(admin()).send();
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        List<JsonNode> found = new ArrayList<>();
        response.json().forEach(a -> {
            if (a.path("target").asString().equals(target)) {
                found.add(a);
            }
        });
        return found;
    }

    @Test
    void eachRoleReachesOnlyItsOwnPart() {
        TestCustomer alice = newCustomer();
        String finance = staff("FINANCE", "finance_fay");

        for (String path : List.of("/api/admin/recon/runs", "/api/admin/recon/issues",
                "/api/admin/withdrawals/attention", "/api/admin/customers?username=" + alice.username())) {
            assertThat(api.get(path).send().status()).as(path).isEqualTo(401);
            assertThat(api.get(path).bearer(alice.token()).send().status()).as(path).isEqualTo(403);
            assertThat(api.get(path).bearer(finance).send().status()).as(path).isEqualTo(200);
            assertThat(api.get(path).bearer(admin()).send().status()).as(path).isEqualTo(200);
        }
        assertThat(api.get("/api/admin/actions").bearer(finance).send().status()).isEqualTo(403);
        assertThat(setStatus(finance, alice, "FROZEN").status()).isEqualTo(403);
        assertThat(setStatus(alice.token(), alice, "FROZEN").status()).isEqualTo(403);
        assertThat(api.get("/api/accounts/me").bearer(admin()).send().status()).isEqualTo(403);
    }

    @Test
    void aFrozenCustomerCannotSendOrWithdrawUntilUnfrozen() {
        TestCustomer alice = fundedCustomer(500_000);
        TestCustomer bob = fundedCustomer(500_000);

        Response frozen = setStatus(admin(), alice, "FROZEN");

        assertThat(frozen.status()).as(frozen.toString()).isEqualTo(200);
        assertThat(frozen.field("status")).isEqualTo("FROZEN");
        assertThat(transfer(alice, bob, 10_000).field("code")).isEqualTo("account_frozen");
        assertThat(transfer(bob, alice, 10_000).field("code")).isEqualTo("recipient_unavailable");
        Response withdrawal = api.post("/api/withdrawals").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 10_000, "beneficiaryAccount", "123456789", "beneficiaryName", "A")).send();
        assertThat(withdrawal.field("code")).isEqualTo("account_frozen");
        assertThat(balance(alice)).isEqualTo(500_000);

        setStatus(admin(), alice, "ACTIVE");

        assertThat(transfer(alice, bob, 10_000).status()).isEqualTo(201);
    }

    @Test
    void everyChangeIsRecordedOnceWithWhoAndWhy() {
        TestCustomer alice = newCustomer();

        setStatus(admin(), alice, "FROZEN");
        setStatus(admin(), alice, "FROZEN");
        setStatus(admin(), alice, "ACTIVE");

        List<JsonNode> actions = actionsOn(alice.id().toString());
        assertThat(actions).extracting(a -> a.path("action").asString())
                .containsExactlyInAnyOrder("CUSTOMER_FROZEN", "CUSTOMER_UNFROZEN");
        assertThat(actions).allSatisfy(a -> {
            assertThat(a.path("adminUsername").asString()).isEqualTo("admin_ann");
            assertThat(a.path("details").asString()).isEqualTo("Reported as stolen");
        });
        assertThatThrownBy(() -> jdbc.sql("UPDATE admin_actions SET details = 'x'").update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM admin_actions").update())
                .hasMessageContaining("append-only");
    }

    /** Transfers race the freeze; whatever the freeze saw is final, because both take the wallet lock. */
    @Test
    void noMoneyLeavesAfterTheFreezeIsConfirmed() throws Exception {
        TestCustomer alice = fundedCustomer(1_000_000);
        TestCustomer bob = newCustomer();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<Integer>> transfers = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                transfers.add(pool.submit(() -> transfer(alice, bob, 1_000).status()));
            }
            Response frozen = setStatus(admin(), alice, "FROZEN");
            long balanceAtFreeze = frozen.json().path("balance").asLong();

            for (Future<Integer> transfer : transfers) {
                assertThat(transfer.get()).isIn(201, 422);
            }
            assertThat(balance(alice)).isEqualTo(balanceAtFreeze);
            assertThat(ledgerBalance(walletId(alice))).isEqualTo(balanceAtFreeze);
        }
    }

    @Test
    void closingOrAnUnknownCustomerIsRefused() {
        assertThat(setStatus(admin(), newCustomer(), "CLOSED").field("code")).isEqualTo("invalid_status");
        assertThat(setStatus(admin(), new TestCustomer(UUID.randomUUID(), "nobody", ""), "FROZEN").status())
                .isEqualTo(404);
        assertThat(api.get("/api/admin/customers?username=nobody_here").bearer(admin()).send().status()).isEqualTo(404);
    }

    @Test
    void aDifferenceIsFoundShownAndResolvedWithANote() {
        clock.set(Instant.parse("2050-03-01T05:00:00Z"));
        LocalDate day = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Ho_Chi_Minh"));
        UUID lineId = FakeBank.get().credit(UUID.randomUUID(), "970412345678", 777_000, clock.instant()).id();
        String finance = staff("FINANCE", "finance_fay");

        Response run = api.put("/api/admin/recon/runs/" + day).bearer(finance).send();
        assertThat(run.status()).as(run.toString()).isEqualTo(200);
        assertThat(run.json().path("differences").asInt()).isEqualTo(1);

        JsonNode issue = openIssue(finance, lineId);
        assertThat(issue.path("kind").asString()).isEqualTo("MISSING_IN_LEDGER");
        String id = issue.path("id").asString();
        Response resolved = resolve(finance, id, "Sent back by the bank");
        assertThat(resolved.field("status")).isEqualTo("RESOLVED");
        assertThat(resolved.field("resolvedBy")).isEqualTo("finance_fay");
        assertThat(openIssue(finance, lineId)).isNull();
        assertThat(resolve(finance, id, "Another reason").field("code")).isEqualTo("issue_already_resolved");
        assertThat(resolve(finance, UUID.randomUUID().toString(), "x").status()).isEqualTo(404);
        assertThat(actionsOn(id)).hasSize(1);
        assertThat(actionsOn(day.toString())).hasSize(1);
    }

    private Response resolve(String token, String issueId, String note) {
        return api.put("/api/admin/recon/issues/" + issueId + "/resolution").bearer(token)
                .json(Map.of("note", note)).send();
    }

    private JsonNode openIssue(String token, UUID bankLineId) {
        for (JsonNode issue : api.get("/api/admin/recon/issues?status=OPEN").bearer(token).send().json()) {
            if (issue.path("bankLineId").asString().equals(bankLineId.toString())) {
                return issue;
            }
        }
        return null;
    }

    @Test
    void aFutureDayAndASilentBankAreAnsweredClearly() {
        String finance = staff("FINANCE", "finance_fay");
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Ho_Chi_Minh"));

        assertThat(api.put("/api/admin/recon/runs/" + today.plusDays(1)).bearer(finance).send().field("code"))
                .isEqualTo("day_not_over");
        FakeBank.get().mode(FakeBank.PayoutMode.ERROR);
        Response down = api.put("/api/admin/recon/runs/" + today).bearer(finance).send();
        assertThat(down.status()).isEqualTo(503);
        assertThat(down.field("code")).isEqualTo("bank_unavailable");
    }

    @Test
    void aPayoutTheBankKeepsRefusingNeedsAttention() {
        TestCustomer alice = fundedCustomer(500_000);
        String id = api.post("/api/withdrawals").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 50_000, "beneficiaryAccount", "123456789", "beneficiaryName", "A")).send()
                .field("id");
        assertThat(needsAttention(id)).isFalse();

        FakeBank.get().mode(FakeBank.PayoutMode.ERROR);
        for (int i = 0; i < 3; i++) {
            dispatcher.dispatchDue();
            clock.advance(Duration.ofSeconds(30));
        }

        assertThat(needsAttention(id)).isTrue();
    }

    private boolean needsAttention(String withdrawalId) {
        for (JsonNode w : api.get("/api/admin/withdrawals/attention").bearer(admin()).send().json()) {
            if (w.path("id").asString().equals(withdrawalId)) {
                return true;
            }
        }
        return false;
    }
}
