package com.financetracker.core.ledger;

import com.financetracker.money.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of a journal entry: a signed amount on one account. Debit = positive, credit =
 * negative, and the legs of an entry sum to zero.
 *
 * <p>For a wallet (a liability), a <b>debit lowers</b> the balance the customer sees and a
 * <b>credit raises</b> it. That is why sending money debits the sender's wallet.
 *
 * @param description statement text shown to the account owner, e.g. "To @bob · lunch"
 */
public record Leg(UUID accountId, Money amount, String description) {

    public static final int MAX_DESCRIPTION = 140;

    public Leg {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(description, "description");
        if (amount.isZero()) {
            throw new IllegalArgumentException("A leg cannot be zero");
        }
        if (description.length() > MAX_DESCRIPTION) {
            description = description.substring(0, MAX_DESCRIPTION);
        }
    }

    /** Lowers a wallet's balance (or raises an asset account). {@code amount} must be positive. */
    public static Leg debit(UUID accountId, Money amount, String description) {
        return new Leg(accountId, amount.requirePositive("Debit"), description);
    }

    /** Raises a wallet's balance (or lowers an asset account). {@code amount} must be positive. */
    public static Leg credit(UUID accountId, Money amount, String description) {
        return new Leg(accountId, amount.requirePositive("Credit").negate(), description);
    }
}
