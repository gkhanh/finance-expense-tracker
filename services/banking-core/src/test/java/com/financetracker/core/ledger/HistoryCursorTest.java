package com.financetracker.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.ledger.internal.HistoryCursor;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HistoryCursorTest {

    @Test
    void roundTripsToTheMicrosecond() {
        HistoryCursor cursor = new HistoryCursor(Instant.parse("2026-12-14T10:15:30.123456Z"), UUID.randomUUID());
        assertThat(HistoryCursor.decode(cursor.encode())).isEqualTo(cursor);
    }

    @Test
    void isUrlSafe() {
        HistoryCursor cursor = new HistoryCursor(Instant.parse("2026-12-14T10:15:30.123456Z"), UUID.randomUUID());
        assertThat(cursor.encode()).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void rejectsAnythingElse() {
        assertThatThrownBy(() -> HistoryCursor.decode("not a cursor")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HistoryCursor.decode("MTIzNA")).isInstanceOf(IllegalArgumentException.class);
    }
}
