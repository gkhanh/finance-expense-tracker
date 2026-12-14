package com.financetracker.core.ledger;

import java.util.UUID;

/** A posting would make a wallet's balance negative. Nothing was written. */
public class InsufficientFundsException extends RuntimeException {

    private final UUID accountId;

    public InsufficientFundsException(UUID accountId) {
        super("Insufficient funds in account " + accountId);
        this.accountId = accountId;
    }

    public UUID accountId() {
        return accountId;
    }
}
