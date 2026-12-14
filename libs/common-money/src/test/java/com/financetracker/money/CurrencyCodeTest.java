package com.financetracker.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CurrencyCodeTest {

    @Test
    void minor_unit_digits_follow_iso_4217() {
        assertThat(CurrencyCode.VND.minorUnitDigits()).isZero();
        assertThat(CurrencyCode.USD.minorUnitDigits()).isEqualTo(2);
        assertThat(CurrencyCode.EUR.minorUnitDigits()).isEqualTo(2);
    }

    @Test
    void parses_known_codes() {
        assertThat(CurrencyCode.parse("VND")).isEqualTo(CurrencyCode.VND);
    }

    @Test
    void rejects_unknown_lowercase_and_missing_codes() {
        assertThatThrownBy(() -> CurrencyCode.parse("JPY"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unsupported currency: JPY");
        assertThatThrownBy(() -> CurrencyCode.parse("vnd")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CurrencyCode.parse(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
