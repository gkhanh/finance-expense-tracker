package com.financetracker.core.ledger;

/** What a journal entry records. With its reference id it is unique: one entry per business event. */
public enum EntryType {
    /** Customer to customer. */
    P2P_TRANSFER,
    /** Demo money from the sandbox (local runs only). */
    SANDBOX_TOP_UP,
    /** A bank transfer arrived: debit BANK_SETTLEMENT, credit the wallet. Reference: deposit id. */
    DEPOSIT,
    /** Money set aside for a payout: debit the wallet, credit WITHDRAWALS_IN_TRANSIT. Reference: withdrawal id. */
    WITHDRAWAL_RESERVED,
    /** The bank paid it out: debit WITHDRAWALS_IN_TRANSIT, credit BANK_SETTLEMENT. */
    WITHDRAWAL_SETTLED,
    /** The payout failed: debit WITHDRAWALS_IN_TRANSIT, credit the wallet (the money comes back). */
    WITHDRAWAL_REVERSED
}
