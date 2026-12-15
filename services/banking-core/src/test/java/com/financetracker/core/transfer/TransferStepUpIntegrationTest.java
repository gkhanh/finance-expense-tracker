package com.financetracker.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import com.financetracker.core.support.TestTokens;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** A stolen access token must not be enough to move a large amount. */
class TransferStepUpIntegrationTest extends IntegrationTestBase {

    private static final long THRESHOLD = 10_000_000;

    private TestCustomer withMfaAge(TestCustomer customer, Duration age) {
        return new TestCustomer(customer.id(), customer.username(), TestTokens.get().withMfaAt(
                customer.id(), customer.username(), clock.instant(), clock.instant().minus(age)));
    }

    @Test
    void aLargeTransferWithAnOldSecondFactorIsRefusedAndWorksAfterStepUp() {
        TestCustomer alice = fundedCustomer(20_000_000);
        TestCustomer bob = newCustomer();
        String key = newKey();

        Response refused = transfer(withMfaAge(alice, Duration.ofMinutes(6)), bob.username(), THRESHOLD, key);

        assertThat(refused.status()).as(refused.toString()).isEqualTo(403);
        assertThat(refused.field("code")).isEqualTo("step_up_required");
        assertThat(balance(alice)).isEqualTo(20_000_000);

        // Same request, same key, fresh token: the refused attempt left nothing behind.
        TestCustomer confirmed = withMfaAge(alice, Duration.ofMinutes(1));
        assertThat(transfer(confirmed, bob.username(), THRESHOLD, key).status()).isEqualTo(201);
        assertThat(transfer(confirmed, bob.username(), THRESHOLD, key).status()).isEqualTo(201);   // a retry
        assertThat(balance(bob)).isEqualTo(THRESHOLD);
    }

    @Test
    void justUnderTheThresholdNeedsNoCode() {
        TestCustomer alice = fundedCustomer(20_000_000);
        TestCustomer bob = newCustomer();

        Response response = transfer(withMfaAge(alice, Duration.ofHours(1)), bob.username(), THRESHOLD - 1, newKey());

        assertThat(response.status()).as(response.toString()).isEqualTo(201);
    }
}
