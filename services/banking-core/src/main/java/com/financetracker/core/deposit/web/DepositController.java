package com.financetracker.core.deposit.web;

import com.financetracker.core.deposit.internal.DepositService;
import com.financetracker.core.deposit.internal.DepositService.DepositAccount;
import com.financetracker.core.shared.security.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DepositController {

    private final DepositService deposits;

    public DepositController(DepositService deposits) {
        this.deposits = deposits;
    }

    /** Where to send money to top up the wallet: the customer's own account number at the bank. */
    @GetMapping("/api/deposits/account")
    DepositAccount account(@AuthenticationPrincipal Jwt jwt) {
        return deposits.accountFor(CurrentUser.from(jwt).id());
    }
}
