package com.financetracker.core.recon;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A difference between the bank's statement and our ledger, for a person to look at.
 *
 * @param bankAmount   what the bank says, money in positive; null if the bank does not have it
 * @param ledgerAmount what we booked; null if we did not
 */
public record ReconIssue(UUID id, LocalDate businessDate, Kind kind, UUID bankLineId, UUID journalEntryId,
                         Long bankAmount, Long ledgerAmount, String currency, String details, Instant occurredAt,
                         Status status, String resolution, String resolvedBy, Instant resolvedAt) {

    public enum Kind { MISSING_IN_LEDGER, MISSING_AT_BANK, AMOUNT_MISMATCH, UNMATCHED_DEPOSIT }

    public enum Status { OPEN, RESOLVED }
}
