package com.financetracker.core.ledger;

/** What a journal entry records. With its reference id it is unique: one entry per business event. */
public enum EntryType {
    /** Customer to customer. */
    P2P_TRANSFER,
    /** Demo money from the sandbox (local runs only). */
    SANDBOX_TOP_UP
}
