package com.financetracker.core.shared.security;

import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.money.Money;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Step-up authentication: a signed-in session is enough for small amounts, but large ones need a
 * second factor proven a few minutes ago. An access token stolen from a browser is then not
 * enough to empty a wallet.
 *
 * <p>The proof is the token's {@code mfa_at} claim. If it is too old the request fails with 403
 * {@code step_up_required} and rolls back, so the client can ask identity-service for a fresh
 * token and send the same request again with the same Idempotency-Key.
 */
@Component
public class StepUp {

    private final CoreProperties.StepUp rules;
    private final Clock clock;

    public StepUp(CoreProperties properties, Clock clock) {
        this.rules = properties.stepUp();
        this.clock = clock;
    }

    /** For money leaving the wallet: only from the configured threshold on. */
    public void requireForAmount(CurrentUser user, Money amount) {
        if (amount.isGreaterThanOrEqualTo(Money.vnd(rules.threshold()))) {
            require(user);
        }
    }

    /** For actions that always need it, whatever the amount. */
    public void require(CurrentUser user) {
        if (user.mfaAt() == null || user.mfaAt().isBefore(clock.instant().minus(rules.maxAge()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "step_up_required",
                    "Confirm this with a code from your authenticator app.");
        }
    }
}
