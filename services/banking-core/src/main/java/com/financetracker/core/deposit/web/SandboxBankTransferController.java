package com.financetracker.core.deposit.web;

import com.financetracker.core.bank.BankClient;
import com.financetracker.core.deposit.internal.DepositService;
import com.financetracker.core.deposit.internal.DepositService.DepositAccount;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sandbox only: "send me money from my bank". It asks the bank simulator to make a transfer to
 * the customer's account number, so the money arrives the real way: signed webhook, inbox,
 * ledger entry. The wallet is credited a moment later, when the webhook arrives.
 *
 * <p>No Idempotency-Key here on purpose: this calls the bank (no database transaction may stay
 * open across that), and a double click only gives the demo user more demo money.
 */
@RestController
@ConditionalOnBooleanProperty("banking.sandbox.enabled")
class SandboxBankTransferController {

    private final DepositService deposits;
    private final BankClient bank;
    private final CoreProperties.Sandbox config;

    SandboxBankTransferController(DepositService deposits, BankClient bank, CoreProperties properties) {
        this.deposits = deposits;
        this.bank = bank;
        this.config = properties.sandbox();
    }

    record BankTransferRequest(@NotNull @Positive Long amount) {}

    record BankTransferResponse(UUID bankTransactionId, String accountNumber, long amount) {}

    @PostMapping("/api/sandbox/bank-transfer")
    @ResponseStatus(HttpStatus.ACCEPTED)
    BankTransferResponse send(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BankTransferRequest request) {
        if (request.amount() > config.maxTopUp()) {
            throw ApiException.unprocessable("amount_out_of_range", "Demo transfers are at most " + config.max() + ".");
        }
        CurrentUser user = CurrentUser.from(jwt);
        DepositAccount account = deposits.accountFor(user.id());
        String sender = user.username() == null ? "Demo sender" : user.username().toUpperCase() + " (demo bank)";
        UUID id = bank.simulateIncomingTransfer(account.accountNumber(), request.amount(), sender);
        return new BankTransferResponse(id, account.accountNumber(), request.amount());
    }
}
