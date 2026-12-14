package com.financetracker.money;

import java.util.Objects;

/**
 * An amount of money: a whole number of minor units plus a currency.
 *
 * <h2>Why {@code long} minor units</h2>
 * {@code double} cannot represent most decimal fractions exactly ({@code 0.1 + 0.2 != 0.3}),
 * so repeated additions drift and balances stop reconciling. Integer minor units are exact,
 * fast, map to Postgres {@code BIGINT}, and a {@code long} holds about 9.2 quintillion ₫,
 * far beyond any real balance.
 *
 * <h2>Rules this type enforces</h2>
 * <ul>
 *   <li>Immutable: every operation returns a new {@code Money}.</li>
 *   <li>Currency-safe: combining or comparing different currencies throws
 *       {@link CurrencyMismatchException}.</li>
 *   <li>Overflow-safe: arithmetic never wraps around silently; it throws
 *       {@link ArithmeticException} instead.</li>
 *   <li>Signed: negative amounts are allowed because ledger postings are signed
 *       (debit positive, credit negative). Business rules such as "a transfer must be
 *       positive" use {@link #requirePositive(String)}.</li>
 * </ul>
 *
 * @param amount   amount in minor units of {@code currency}
 * @param currency the currency, never null
 */
public record Money(long amount, CurrencyCode currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(currency, "currency");
    }

    public static Money of(long amount, CurrencyCode currency) {
        return new Money(amount, currency);
    }

    /** Shortcut for VND, where 1 minor unit is 1 ₫. */
    public static Money vnd(long amount) {
        return new Money(amount, CurrencyCode.VND);
    }

    public static Money zero(CurrencyCode currency) {
        return new Money(0, currency);
    }

    /**
     * Adds all amounts. Returns zero in {@code currency} for an empty input.
     *
     * @throws CurrencyMismatchException if any amount is not in {@code currency}
     * @throws ArithmeticException       if the total does not fit in a {@code long}
     */
    public static Money sum(Iterable<Money> amounts, CurrencyCode currency) {
        Money total = zero(currency);
        for (Money amount : amounts) {
            total = total.plus(amount);
        }
        return total;
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        try {
            return new Money(Math.addExact(amount, other.amount), currency);
        } catch (ArithmeticException e) {
            throw overflow(this + " + " + other);
        }
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        try {
            return new Money(Math.subtractExact(amount, other.amount), currency);
        } catch (ArithmeticException e) {
            throw overflow(this + " - " + other);
        }
    }

    /** The same amount with the opposite sign, e.g. to build the credit side of a posting. */
    public Money negate() {
        try {
            return new Money(Math.negateExact(amount), currency);
        } catch (ArithmeticException e) {
            throw overflow("-(" + this + ")");
        }
    }

    public boolean isZero() {
        return amount == 0;
    }

    public boolean isPositive() {
        return amount > 0;
    }

    public boolean isNegative() {
        return amount < 0;
    }

    public boolean isGreaterThan(Money other) {
        return compareTo(other) > 0;
    }

    public boolean isGreaterThanOrEqualTo(Money other) {
        return compareTo(other) >= 0;
    }

    public boolean isLessThan(Money other) {
        return compareTo(other) < 0;
    }

    /**
     * Returns this amount if it is strictly positive.
     *
     * @param what name used in the error message, e.g. {@code "Transfer amount"}
     * @throws IllegalArgumentException if the amount is zero or negative
     */
    public Money requirePositive(String what) {
        if (amount <= 0) {
            throw new IllegalArgumentException(what + " must be positive but was " + this);
        }
        return this;
    }

    /**
     * Compares two amounts of the same currency.
     *
     * @throws CurrencyMismatchException if the currencies differ; there is no meaningful
     *                                   order between 100 VND and 1 USD without a rate
     */
    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return Long.compare(amount, other.amount);
    }

    /**
     * Human-readable form with grouping and the right number of decimals, for emails and
     * logs: {@code 1,500,000 VND}, {@code 12.50 USD}, {@code -0.05 EUR}.
     * Built with string operations only, so no floating point is involved.
     */
    public String toDisplayString() {
        String digits = Long.toString(amount);
        boolean negative = digits.startsWith("-");
        if (negative) {
            digits = digits.substring(1);
        }
        int scale = currency.minorUnitDigits();
        if (digits.length() <= scale) {
            digits = "0".repeat(scale - digits.length() + 1) + digits;
        }
        String integerPart = digits.substring(0, digits.length() - scale);
        String fractionPart = digits.substring(digits.length() - scale);

        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < integerPart.length(); i++) {
            if (i > 0 && (integerPart.length() - i) % 3 == 0) {
                grouped.append(',');
            }
            grouped.append(integerPart.charAt(i));
        }
        return (negative ? "-" : "") + grouped + (scale > 0 ? "." + fractionPart : "") + " " + currency;
    }

    @Override
    public String toString() {
        return toDisplayString();
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (currency != other.currency) {
            throw new CurrencyMismatchException(currency, other.currency);
        }
    }

    private static ArithmeticException overflow(String expression) {
        return new ArithmeticException("Money overflow: " + expression);
    }
}
