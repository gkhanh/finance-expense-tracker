package com.financetracker.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Example-based tests: one concrete case per rule, readable as documentation. */
class MoneyTest {

    @Nested
    class Arithmetic {

        @Test
        void adds_and_subtracts_exactly() {
            Money balance = Money.vnd(1_500_000);

            assertThat(balance.plus(Money.vnd(250_000))).isEqualTo(Money.vnd(1_750_000));
            assertThat(balance.minus(Money.vnd(1_500_000))).isEqualTo(Money.vnd(0));
        }

        @Test
        void decimal_fractions_do_not_drift_like_double() {
            // With double, 0.1 + 0.2 = 0.30000000000000004. In cents it is exact.
            Money total = Money.of(10, CurrencyCode.USD).plus(Money.of(20, CurrencyCode.USD));

            assertThat(total).isEqualTo(Money.of(30, CurrencyCode.USD));
        }

        @Test
        void negate_flips_the_sign_for_the_credit_side_of_a_posting() {
            assertThat(Money.vnd(50_000).negate()).isEqualTo(Money.vnd(-50_000));
        }

        @Test
        void sum_of_empty_list_is_zero_in_the_given_currency() {
            assertThat(Money.sum(List.of(), CurrencyCode.VND)).isEqualTo(Money.zero(CurrencyCode.VND));
        }

        @Test
        void sum_of_a_balanced_journal_entry_is_zero() {
            // Alice sends Bob 100,000: Alice's wallet -100,000, Bob's wallet +100,000.
            List<Money> postings = List.of(Money.vnd(-100_000), Money.vnd(100_000));

            assertThat(Money.sum(postings, CurrencyCode.VND).isZero()).isTrue();
        }
    }

    @Nested
    class Overflow {

        @Test
        void plus_throws_instead_of_wrapping_to_a_negative_number() {
            Money max = Money.vnd(Long.MAX_VALUE);

            assertThatThrownBy(() -> max.plus(Money.vnd(1)))
                    .isInstanceOf(ArithmeticException.class)
                    .hasMessageContaining("Money overflow");
        }

        @Test
        void minus_throws_on_underflow() {
            assertThatThrownBy(() -> Money.vnd(Long.MIN_VALUE).minus(Money.vnd(1)))
                    .isInstanceOf(ArithmeticException.class);
        }

        @Test
        void negate_of_the_smallest_long_throws() {
            assertThatThrownBy(() -> Money.vnd(Long.MIN_VALUE).negate())
                    .isInstanceOf(ArithmeticException.class);
        }
    }

    @Nested
    class CurrencySafety {

        @Test
        void adding_different_currencies_throws() {
            assertThatThrownBy(() -> Money.vnd(100).plus(Money.of(100, CurrencyCode.USD)))
                    .isInstanceOf(CurrencyMismatchException.class)
                    .hasMessage("Currency mismatch: expected VND but was USD");
        }

        @Test
        void comparing_different_currencies_throws() {
            assertThatThrownBy(() -> Money.vnd(100).isGreaterThan(Money.of(1, CurrencyCode.EUR)))
                    .isInstanceOf(CurrencyMismatchException.class);
        }

        @Test
        void sum_rejects_an_amount_in_another_currency() {
            List<Money> mixed = List.of(Money.vnd(1), Money.of(1, CurrencyCode.USD));

            assertThatThrownBy(() -> Money.sum(mixed, CurrencyCode.VND))
                    .isInstanceOf(CurrencyMismatchException.class);
        }

        @Test
        void currency_is_required() {
            assertThatThrownBy(() -> Money.of(1, null)).isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class Comparisons {

        @Test
        void compares_by_amount() {
            Money balance = Money.vnd(100_000);

            assertThat(balance.isGreaterThanOrEqualTo(Money.vnd(100_000))).isTrue();
            assertThat(balance.isGreaterThan(Money.vnd(100_000))).isFalse();
            assertThat(balance.isLessThan(Money.vnd(100_001))).isTrue();
        }

        @Test
        void sign_checks() {
            assertThat(Money.vnd(1).isPositive()).isTrue();
            assertThat(Money.vnd(-1).isNegative()).isTrue();
            assertThat(Money.vnd(0).isZero()).isTrue();
        }

        @Test
        void requirePositive_rejects_zero_and_negative_amounts() {
            assertThat(Money.vnd(1).requirePositive("Transfer amount")).isEqualTo(Money.vnd(1));
            assertThatThrownBy(() -> Money.vnd(0).requirePositive("Transfer amount"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Transfer amount must be positive but was 0 VND");
            assertThatThrownBy(() -> Money.vnd(-5).requirePositive("Transfer amount"))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void equal_amounts_are_equal_values() {
            assertThat(Money.vnd(42)).isEqualTo(Money.of(42, CurrencyCode.VND)).hasSameHashCodeAs(Money.vnd(42));
            assertThat(Money.vnd(42)).isNotEqualTo(Money.of(42, CurrencyCode.USD));
        }
    }

    @Nested
    class Display {

        @Test
        void vnd_has_no_decimals_and_groups_thousands() {
            assertThat(Money.vnd(1_500_000).toDisplayString()).isEqualTo("1,500,000 VND");
            assertThat(Money.vnd(999).toDisplayString()).isEqualTo("999 VND");
            assertThat(Money.vnd(0).toDisplayString()).isEqualTo("0 VND");
        }

        @Test
        void two_digit_currencies_show_cents() {
            assertThat(Money.of(1250, CurrencyCode.USD).toDisplayString()).isEqualTo("12.50 USD");
            assertThat(Money.of(5, CurrencyCode.EUR).toDisplayString()).isEqualTo("0.05 EUR");
            assertThat(Money.of(123_456_789, CurrencyCode.USD).toDisplayString()).isEqualTo("1,234,567.89 USD");
        }

        @Test
        void negative_amounts_keep_their_sign() {
            assertThat(Money.vnd(-1_000).toDisplayString()).isEqualTo("-1,000 VND");
            assertThat(Money.of(-5, CurrencyCode.USD).toDisplayString()).isEqualTo("-0.05 USD");
        }

        @Test
        void extreme_values_format_without_overflow() {
            assertThat(Money.vnd(Long.MIN_VALUE).toDisplayString()).isEqualTo("-9,223,372,036,854,775,808 VND");
        }
    }
}
