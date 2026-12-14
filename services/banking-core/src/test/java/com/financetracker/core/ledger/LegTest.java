package com.financetracker.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.money.Money;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LegTest {

    private final UUID account = UUID.randomUUID();

    @Test
    void debitIsPositiveAndCreditIsNegative() {
        assertThat(Leg.debit(account, Money.vnd(500), "x").amount()).isEqualTo(Money.vnd(500));
        assertThat(Leg.credit(account, Money.vnd(500), "x").amount()).isEqualTo(Money.vnd(-500));
    }

    @Test
    void amountsMustBePositiveWhenNamedAsDebitOrCredit() {
        assertThatThrownBy(() -> Leg.debit(account, Money.vnd(-1), "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Leg.credit(account, Money.vnd(0), "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void longDescriptionsAreCut() {
        assertThat(Leg.debit(account, Money.vnd(1), "a".repeat(300)).description()).hasSize(Leg.MAX_DESCRIPTION);
    }
}
