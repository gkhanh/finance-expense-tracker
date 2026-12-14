package com.financetracker.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;

/**
 * Property-based tests: jqwik generates thousands of random inputs (including edge cases such
 * as 0, 1, Long.MAX_VALUE) and checks that each invariant holds for all of them.
 * BigInteger is used here only as an independent oracle, never in production code.
 */
class MoneyPropertiesTest {

    /** Realistic balances: up to one quadrillion ₫, positive or negative. */
    private static final long LIMIT = 1_000_000_000_000_000L;

    @Property
    void addition_is_commutative(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long a,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long b) {
        assertThat(Money.vnd(a).plus(Money.vnd(b))).isEqualTo(Money.vnd(b).plus(Money.vnd(a)));
    }

    @Property
    void addition_is_associative(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long a,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long b,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long c) {
        Money left = Money.vnd(a).plus(Money.vnd(b)).plus(Money.vnd(c));
        Money right = Money.vnd(a).plus(Money.vnd(b).plus(Money.vnd(c)));
        assertThat(left).isEqualTo(right);
    }

    @Property
    void subtracting_what_was_added_restores_the_original(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long a,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long b) {
        assertThat(Money.vnd(a).plus(Money.vnd(b)).minus(Money.vnd(b))).isEqualTo(Money.vnd(a));
    }

    @Property
    void negating_twice_is_identity(@ForAll @LongRange(min = Long.MIN_VALUE + 1) long a) {
        assertThat(Money.vnd(a).negate().negate()).isEqualTo(Money.vnd(a));
    }

    /** For any two longs: either the exact sum fits and is returned, or the call throws. */
    @Property(tries = 5000)
    void plus_is_exact_or_throws_never_wraps(@ForAll long a, @ForAll long b) {
        BigInteger exact = BigInteger.valueOf(a).add(BigInteger.valueOf(b));
        boolean fits = exact.bitLength() < Long.SIZE;

        if (fits) {
            assertThat(Money.vnd(a).plus(Money.vnd(b)).amount()).isEqualTo(exact.longValueExact());
        } else {
            assertThatThrownBy(() -> Money.vnd(a).plus(Money.vnd(b))).isInstanceOf(ArithmeticException.class);
        }
    }

    @Property(tries = 5000)
    void minus_is_exact_or_throws_never_wraps(@ForAll long a, @ForAll long b) {
        BigInteger exact = BigInteger.valueOf(a).subtract(BigInteger.valueOf(b));
        boolean fits = exact.bitLength() < Long.SIZE;

        if (fits) {
            assertThat(Money.vnd(a).minus(Money.vnd(b)).amount()).isEqualTo(exact.longValueExact());
        } else {
            assertThatThrownBy(() -> Money.vnd(a).minus(Money.vnd(b))).isInstanceOf(ArithmeticException.class);
        }
    }

    /**
     * The double-entry invariant: if every movement is recorded as a debit and a matching
     * credit, all postings together always sum to zero.
     */
    @Property
    void postings_built_from_debit_and_credit_pairs_sum_to_zero(
            @ForAll @Size(max = 50) List<@LongRange(min = 1, max = 1_000_000_000_000L) Long> movements) {
        List<Money> postings = new ArrayList<>();
        for (long movement : movements) {
            Money amount = Money.vnd(movement);
            postings.add(amount);
            postings.add(amount.negate());
        }
        assertThat(Money.sum(postings, CurrencyCode.VND)).isEqualTo(Money.zero(CurrencyCode.VND));
    }

    @Property
    void ordering_matches_the_amounts(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long a,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long b) {
        assertThat(Integer.signum(Money.vnd(a).compareTo(Money.vnd(b)))).isEqualTo(Long.signum(a - b));
    }

    @Property
    void different_currencies_never_combine(
            @ForAll("currencyPairs") CurrencyCode[] pair, @ForAll long a, @ForAll long b) {
        Money left = Money.of(a, pair[0]);
        Money right = Money.of(b, pair[1]);

        assertThatThrownBy(() -> left.plus(right)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> left.minus(right)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> left.compareTo(right)).isInstanceOf(CurrencyMismatchException.class);
    }

    /** Removing the formatting from the display string gives back exactly the stored digits. */
    @Property
    void display_string_preserves_every_digit(@ForAll long amount, @ForAll CurrencyCode currency) {
        String display = Money.of(amount, currency).toDisplayString();
        String digitsOnly = display.substring(0, display.lastIndexOf(' ')).replace(",", "").replace(".", "");

        assertThat(new BigInteger(digitsOnly)).isEqualTo(BigInteger.valueOf(amount));
        assertThat(display).endsWith(" " + currency.name());
    }

    @Provide
    Arbitrary<CurrencyCode[]> currencyPairs() {
        Arbitrary<CurrencyCode> currencies = Arbitraries.of(CurrencyCode.class);
        return currencies.tuple2()
                .filter(t -> t.get1() != t.get2())
                .map(t -> new CurrencyCode[] {t.get1(), t.get2()});
    }
}
