package com.financetracker.core.sandbox;

import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Leg;
import com.financetracker.core.ledger.PostedEntry;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.shared.idempotency.IdempotentRequests;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo money for local runs and tests, until real deposits arrive through the bank (M3).
 *
 * <p>It still goes through the ledger like a real deposit (debit {@code BANK_SETTLEMENT}, credit
 * the wallet), so every invariant holds. The bean does not exist unless
 * {@code banking.sandbox.enabled=true}: in production the endpoints are plain 404s.
 */
@RestController
@ConditionalOnBooleanProperty("banking.sandbox.enabled")
class SandboxController {

    private final Ledger ledger;
    private final IdempotentRequests idempotent;
    private final CoreProperties.Sandbox config;

    SandboxController(Ledger ledger, IdempotentRequests idempotent, CoreProperties properties) {
        this.ledger = ledger;
        this.idempotent = idempotent;
        this.config = properties.sandbox();
    }

    record TopUpRequest(@NotNull @Positive Long amount) {}

    record TopUpResponse(UUID id, long amount, String currency, long balance) {}

    record SandboxInfo(boolean enabled, long maxTopUp, String currency) {}

    @GetMapping("/api/sandbox")
    SandboxInfo info() {
        return new SandboxInfo(true, config.maxTopUp(), Ledger.CURRENCY.name());
    }

    @PostMapping("/api/sandbox/top-up")
    ResponseEntity<String> topUp(@AuthenticationPrincipal Jwt jwt,
                                 @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key,
                                 @Valid @RequestBody TopUpRequest request) {
        CurrentUser user = CurrentUser.from(jwt);
        return idempotent.execute(user.id(), key, "sandbox-top-up", request, HttpStatus.CREATED, () -> {
            Money amount = Money.vnd(request.amount());
            if (amount.isGreaterThan(config.max())) {
                throw ApiException.unprocessable("amount_out_of_range", "Demo top-ups are at most " + config.max() + ".");
            }
            Wallet wallet = ledger.findWallet(user.id())
                    .orElseThrow(() -> ApiException.conflict("account_not_ready",
                            "Your account is being set up. Try again in a moment."));
            UUID topUpId = UUID.randomUUID();
            PostedEntry entry = ledger.post(EntryType.SANDBOX_TOP_UP, topUpId, List.of(
                    Leg.debit(ledger.systemAccount(AccountType.BANK_SETTLEMENT), amount, "Demo money"),
                    Leg.credit(wallet.id(), amount, "Demo money")));
            return new TopUpResponse(topUpId, amount.amount(), amount.currency().name(),
                    entry.balanceOf(wallet.id()).amount());
        });
    }
}
