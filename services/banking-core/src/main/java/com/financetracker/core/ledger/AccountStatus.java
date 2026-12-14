package com.financetracker.core.ledger;

/** FROZEN blocks outgoing money (set by back office in M4); CLOSED accounts take no postings. */
public enum AccountStatus {
    ACTIVE,
    FROZEN,
    CLOSED
}
