package com.financetracker.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;

/**
 * M2's "done when": 1,000 concurrent random transfers among 10 wallets, including A→B and B→A
 * at the same moment. Locking both wallets in ascending id order means no deadlock; the CHECK
 * and the balance test under the lock mean no negative balance; one transaction per transfer
 * means money is neither created nor destroyed.
 */
class TransferConcurrencyIntegrationTest extends IntegrationTestBase {

    private static final int WALLETS = 10;
    private static final int TRANSFERS = 1_000;
    private static final long START_BALANCE = 1_000_000;

    @Test
    void concurrentRandomTransfersKeepEveryInvariant() throws Exception {
        List<TestCustomer> customers = new ArrayList<>();
        for (int i = 0; i < WALLETS; i++) {
            customers.add(fundedCustomer(START_BALANCE));
        }

        List<Response> responses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            List<Callable<Response>> calls = new ArrayList<>();
            for (int i = 0; i < TRANSFERS; i++) {
                calls.add(() -> {
                    ThreadLocalRandom random = ThreadLocalRandom.current();
                    int from = random.nextInt(WALLETS);
                    int to = (from + 1 + random.nextInt(WALLETS - 1)) % WALLETS;
                    long amount = 1_000 + random.nextLong(300_000);
                    return transfer(customers.get(from), customers.get(to), amount);
                });
            }
            for (Future<Response> future : pool.invokeAll(calls)) {
                responses.add(future.get());
            }
        }

        // Every request either moved money or was refused for lack of it; no 5xx, no deadlock.
        assertThat(responses).allSatisfy(response -> assertThat(response.status() == 201
                || "insufficient_funds".equals(response.field("code"))).as(response.toString()).isTrue());
        assertThat(responses).filteredOn(r -> r.status() == 201).hasSizeGreaterThan(TRANSFERS / 2);

        long total = 0;
        for (TestCustomer customer : customers) {
            UUID wallet = walletId(customer);
            long cached = balance(customer);
            assertThat(cached).as("balance of %s", customer.username()).isNotNegative();
            assertThat(ledgerBalance(wallet)).as("cached = −sum(postings)").isEqualTo(cached);
            assertThat(lowestBalanceAfter(wallet)).as("no statement line went below zero").isNotNegative();
            total += cached;
        }
        assertThat(total).as("money is neither created nor destroyed").isEqualTo(WALLETS * START_BALANCE);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM (SELECT entry_id FROM postings GROUP BY entry_id "
                + "HAVING SUM(amount) <> 0) unbalanced").query(Long.class).single()).isZero();
        long completed = responses.stream().filter(r -> r.status() == 201).count();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM transfers WHERE sender_id IN (:ids)")
                .param("ids", customers.stream().map(TestCustomer::id).toList())
                .query(Long.class).single()).isEqualTo(completed);
    }

    /**
     * The test clock is frozen, so concurrent postings share one created_at and "the last line"
     * is not defined here (in production post() reads the clock after taking the lock, so time
     * follows lock order). What must hold in any order: no running balance was ever negative.
     */
    private long lowestBalanceAfter(UUID walletId) {
        return jdbc.sql("SELECT MIN(balance_after) FROM postings WHERE account_id = :id")
                .param("id", walletId)
                .query(Long.class)
                .single();
    }
}
