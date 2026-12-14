package com.financetracker.core.ledger;

import java.util.UUID;

/** The business event already has its journal entry; posting it again would count money twice. */
public class DuplicateEntryException extends RuntimeException {

    public DuplicateEntryException(EntryType type, UUID referenceId) {
        super("A " + type + " entry for " + referenceId + " already exists");
    }
}
