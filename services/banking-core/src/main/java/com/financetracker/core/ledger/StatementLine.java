package com.financetracker.core.ledger;

import com.financetracker.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of a wallet statement, from the customer's point of view.
 *
 * @param amount       positive = money in, negative = money out (the negated posting)
 * @param balanceAfter the wallet balance right after this line
 */
public record StatementLine(UUID id, UUID entryId, EntryType type, UUID referenceId, Money amount,
                            Money balanceAfter, String description, Instant createdAt) {}
