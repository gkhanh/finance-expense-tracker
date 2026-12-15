package com.financetracker.core.recon.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.recon.internal.StatementMatcher.Difference;
import com.financetracker.core.recon.internal.StatementMatcher.Movement;
import com.financetracker.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatementMatcherTest {

    private static Movement movement(String key, long amount) {
        return new Movement(UUID.randomUUID(), key, Money.vnd(amount), Instant.EPOCH, key);
    }

    @Test
    void equalMovementsMatchInAnyOrder() {
        assertThat(StatementMatcher.compare(
                List.of(movement("a", 100), movement("b", -200)),
                List.of(movement("b", -200), movement("a", 100)))).isEmpty();
    }

    @Test
    void whatOneSideLacksIsADifference() {
        Movement onlyBank = movement("a", 100);
        Movement onlyLedger = movement("b", 100);

        assertThat(StatementMatcher.compare(List.of(onlyBank), List.of(onlyLedger)))
                .containsExactlyInAnyOrder(new Difference(onlyBank, null), new Difference(null, onlyLedger));
    }

    @Test
    void theSameKeyWithAnotherAmountIsOneDifference() {
        Movement line = movement("a", 100);
        Movement entry = movement("a", 90);

        assertThat(StatementMatcher.compare(List.of(line), List.of(entry)))
                .containsExactly(new Difference(line, entry));
    }

    @Test
    void aSecondBankLineForOneEntryIsLeftOver() {
        Movement first = movement("payout:1", -100);
        Movement second = movement("payout:1", -100);

        assertThat(StatementMatcher.compare(List.of(first, second), List.of(movement("payout:1", -100))))
                .containsExactly(new Difference(second, null));
    }
}
