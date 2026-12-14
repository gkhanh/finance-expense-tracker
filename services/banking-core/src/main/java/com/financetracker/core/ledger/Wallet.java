package com.financetracker.core.ledger;

import com.financetracker.money.Money;
import java.util.UUID;

/** A customer's wallet as seen at one moment: the cached, never-negative balance. */
public record Wallet(UUID id, UUID ownerId, Money balance, AccountStatus status) {

    public boolean isActive() {
        return status == AccountStatus.ACTIVE;
    }
}
