package com.financetracker.core.ledger;

import com.financetracker.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * One movement on a system account, for reconciliation.
 *
 * @param amount as posted: debit positive, credit negative
 */
public record SystemPosting(UUID entryId, EntryType type, UUID referenceId, Money amount, Instant createdAt) {}
