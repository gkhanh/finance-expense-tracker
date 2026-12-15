package com.financetracker.core.recon.internal;

import com.financetracker.money.Money;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Compares two lists of movements that should say the same thing. Pure logic, no database.
 *
 * <p>Movements are paired by key, one to one. If the bank paid the same withdrawal twice, both
 * its lines carry the same key and our ledger has one entry, so the second line is left over.
 * Asking only "does this key exist on the other side" would miss that.
 */
final class StatementMatcher {

    private StatementMatcher() {}

    /**
     * @param id     the bank line or the journal entry
     * @param key    what both sides know about the movement
     * @param amount signed: money in positive, money out negative
     */
    record Movement(UUID id, String key, Money amount, Instant at, String details) {}

    /** One side is null when the movement is missing there; both are set when the amounts differ. */
    record Difference(Movement bank, Movement ledger) {
        Movement about() {
            return bank != null ? bank : ledger;
        }
    }

    static List<Difference> compare(List<Movement> bank, List<Movement> ledger) {
        Map<String, List<Movement>> ledgerByKey = new LinkedHashMap<>();
        ledger.forEach(entry -> ledgerByKey.computeIfAbsent(entry.key(), k -> new ArrayList<>()).add(entry));

        List<Difference> differences = new ArrayList<>();
        for (Movement line : bank) {
            List<Movement> candidates = ledgerByKey.getOrDefault(line.key(), List.of());
            if (candidates.isEmpty()) {
                differences.add(new Difference(line, null));
                continue;
            }
            Movement entry = candidates.removeFirst();
            if (!entry.amount().equals(line.amount())) {
                differences.add(new Difference(line, entry));
            }
        }
        ledgerByKey.values().forEach(left -> left.forEach(entry -> differences.add(new Difference(null, entry))));
        return differences;
    }
}
