package com.financetracker.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The account screen: balance, statement pages, one line, and the sandbox top-up. */
class StatementIntegrationTest extends IntegrationTestBase {

    @Test
    void newWalletIsEmptyAndActive() {
        TestCustomer alice = newCustomer();
        Response account = api.get("/api/accounts/me").bearer(alice.token()).send();
        assertThat(account.json().path("balance").asLong()).isZero();
        assertThat(account.field("currency")).isEqualTo("VND");
        assertThat(account.field("status")).isEqualTo("ACTIVE");
        assertThat(api.get("/api/transactions").bearer(alice.token()).send().json().path("items")).isEmpty();
    }

    @Test
    void historyPagesWithACursorNewestFirstWithoutGapsOrRepeats() {
        TestCustomer alice = fundedCustomer(1_000_000);
        TestCustomer bob = newCustomer();
        for (int i = 1; i <= 5; i++) {
            clock.advance(Duration.ofSeconds(1));
            assertThat(transfer(alice, bob, i * 1_000L).status()).isEqualTo(201);
        }

        List<Long> amounts = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            Response page = api.get("/api/transactions?limit=2" + (cursor == null ? "" : "&cursor=" + cursor))
                    .bearer(alice.token()).send();
            assertThat(page.status()).as(page.toString()).isEqualTo(200);
            page.json().path("items").forEach(item -> amounts.add(item.path("amount").asLong()));
            JsonNode next = page.json().path("nextCursor");
            cursor = next.isNull() || next.isMissingNode() ? null : next.asString();
            pages++;
        } while (cursor != null);

        // 5 transfers out (newest first) + the top-up: 6 lines on 3 pages.
        assertThat(pages).isEqualTo(3);
        assertThat(amounts).containsExactly(-5_000L, -4_000L, -3_000L, -2_000L, -1_000L, 1_000_000L);
    }

    @Test
    void aLineIsVisibleOnlyToItsOwner() {
        TestCustomer alice = fundedCustomer(50_000);
        TestCustomer eve = newCustomer();
        String lineId = api.get("/api/transactions?limit=1").bearer(alice.token()).send()
                .json().path("items").get(0).path("id").asString();

        Response mine = api.get("/api/transactions/" + lineId).bearer(alice.token()).send();
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.field("type")).isEqualTo("SANDBOX_TOP_UP");
        assertThat(mine.field("description")).isEqualTo("Demo money");
        Response theirs = api.get("/api/transactions/" + lineId).bearer(eve.token()).send();
        assertThat(theirs.status()).isEqualTo(404);
        assertThat(theirs.field("code")).isEqualTo("transaction_not_found");
    }

    @Test
    void badPagingParametersAreRejected() {
        TestCustomer alice = newCustomer();
        assertThat(api.get("/api/transactions?limit=0").bearer(alice.token()).send().field("code"))
                .isEqualTo("invalid_limit");
        assertThat(api.get("/api/transactions?limit=101").bearer(alice.token()).send().field("code"))
                .isEqualTo("invalid_limit");
        assertThat(api.get("/api/transactions?cursor=not-a-cursor").bearer(alice.token()).send().field("code"))
                .isEqualTo("invalid_cursor");
    }

    @Test
    void sandboxTopUpIsLimitedAndBalancedAgainstTheBankSettlementAccount() {
        TestCustomer alice = newCustomer();
        Response info = api.get("/api/sandbox").bearer(alice.token()).send();
        assertThat(info.json().path("maxTopUp").asLong()).isEqualTo(100_000_000);

        Response tooMuch = api.post("/api/sandbox/top-up").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 100_000_001)).send();
        assertThat(tooMuch.status()).isEqualTo(422);

        Response ok = api.post("/api/sandbox/top-up").bearer(alice.token()).header("Idempotency-Key", newKey())
                .json(Map.of("amount", 25_000)).send();
        assertThat(ok.status()).isEqualTo(201);
        assertThat(ok.json().path("balance").asLong()).isEqualTo(25_000);

        // The other leg: a debit on the BANK_SETTLEMENT system account, in the same entry.
        long settlementLegs = jdbc.sql("""
                        SELECT COUNT(*) FROM postings p JOIN accounts a ON a.id = p.account_id
                        WHERE a.type = 'BANK_SETTLEMENT' AND p.amount = 25000 AND p.entry_id =
                          (SELECT entry_id FROM postings WHERE account_id = :wallet)
                        """)
                .param("wallet", walletId(alice))
                .query(Long.class).single();
        assertThat(settlementLegs).isEqualTo(1);
    }
}
