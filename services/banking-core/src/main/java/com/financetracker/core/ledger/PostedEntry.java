package com.financetracker.core.ledger;

import com.financetracker.money.Money;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** A committed journal entry and the new balance of each wallet it touched. */
public record PostedEntry(UUID entryId, Instant postedAt, Map<UUID, Money> walletBalances) {

    public Money balanceOf(UUID walletId) {
        Money balance = walletBalances.get(walletId);
        if (balance == null) {
            throw new IllegalArgumentException("Entry " + entryId + " did not touch wallet " + walletId);
        }
        return balance;
    }
}
