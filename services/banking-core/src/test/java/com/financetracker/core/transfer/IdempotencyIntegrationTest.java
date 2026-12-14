package com.financetracker.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * The retry story of a mobile client: a lost response is retried with the same Idempotency-Key,
 * and the money must move exactly once.
 */
class IdempotencyIntegrationTest extends IntegrationTestBase {

    @Test
    void retryWithTheSameKeyReplaysTheFirstAnswer() {
        TestCustomer alice = fundedCustomer(100_000);
        TestCustomer bob = newCustomer();
        String key = newKey();

        Response first = transfer(alice, bob.username(), 10_000, key);
        Response retry = transfer(alice, bob.username(), 10_000, key);

        assertThat(first.status()).isEqualTo(201);
        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(first.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(retry.field("id")).isEqualTo(first.field("id"));
        assertThat(balance(alice)).isEqualTo(90_000);
        assertThat(balance(bob)).isEqualTo(10_000);
    }

    @Test
    void sameKeyWithADifferentBodyIsRejected() {
        TestCustomer alice = fundedCustomer(100_000);
        TestCustomer bob = newCustomer();
        String key = newKey();
        transfer(alice, bob.username(), 10_000, key);

        Response changed = transfer(alice, bob.username(), 20_000, key);

        assertThat(changed.status()).isEqualTo(422);
        assertThat(changed.field("code")).isEqualTo("idempotency_key_reused");
        assertThat(balance(alice)).isEqualTo(90_000);
    }

    @Test
    void keysAreScopedPerUser() {
        TestCustomer alice = fundedCustomer(100_000);
        TestCustomer bob = fundedCustomer(100_000);
        TestCustomer carol = newCustomer();
        String key = newKey();

        assertThat(transfer(alice, carol.username(), 10_000, key).status()).isEqualTo(201);
        Response bobs = transfer(bob, carol.username(), 10_000, key);

        assertThat(bobs.status()).isEqualTo(201);
        assertThat(bobs.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(balance(carol)).isEqualTo(20_000);
    }

    @Test
    void aRejectedRequestIsNotStoredSoItsRetryIsEvaluatedAgain() {
        TestCustomer alice = fundedCustomer(5_000);
        TestCustomer bob = newCustomer();
        String key = newKey();

        assertThat(transfer(alice, bob.username(), 10_000, key).field("code")).isEqualTo("insufficient_funds");
        topUp(alice, 5_000);
        Response retry = transfer(alice, bob.username(), 10_000, key);

        assertThat(retry.status()).isEqualTo(201);
        assertThat(balance(bob)).isEqualTo(10_000);
    }

    @Test
    void aKeyUsedForATopUpCannotBeReplayedAsATransfer() {
        TestCustomer alice = fundedCustomer(50_000);
        TestCustomer bob = newCustomer();
        String key = newKey();
        api.post("/api/sandbox/top-up").bearer(alice.token()).header("Idempotency-Key", key)
                .json(java.util.Map.of("amount", 10_000)).send();

        Response transfer = transfer(alice, bob.username(), 10_000, key);

        assertThat(transfer.field("code")).isEqualTo("idempotency_key_reused");
        assertThat(balance(bob)).isZero();
    }

    @Test
    void parallelRequestsWithTheSameKeySendTheMoneyOnce() throws Exception {
        TestCustomer alice = fundedCustomer(1_000_000);
        TestCustomer bob = newCustomer();
        String key = newKey();

        List<Response> responses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Response>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(() -> transfer(alice, bob.username(), 10_000, key));
            }
            for (Future<Response> future : pool.invokeAll(calls)) {
                responses.add(future.get());
            }
        }

        // The first INSERT of the key wins; the others wait on its primary key, then replay.
        assertThat(responses).allSatisfy(r -> assertThat(r.status()).as(r.toString()).isEqualTo(201));
        assertThat(responses.stream().map(r -> r.field("id")).distinct()).hasSize(1);
        assertThat(balance(alice)).isEqualTo(990_000);
        assertThat(balance(bob)).isEqualTo(10_000);
    }
}
