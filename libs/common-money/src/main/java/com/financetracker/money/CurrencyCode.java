package com.financetracker.money;

/**
 * Currencies the system knows about, with their ISO 4217 minor-unit digits.
 *
 * <p>Amounts are always stored in minor units: for VND (0 digits) 1 means 1 ₫, for USD
 * (2 digits) 1 means 1 cent. Only VND is enabled for customers today; USD and EUR exist so
 * that currency-safety is exercised by tests and multi-currency can be added later
 * without changing the data model.
 */
public enum CurrencyCode {
    VND(0),
    USD(2),
    EUR(2);

    private final int minorUnitDigits;

    CurrencyCode(int minorUnitDigits) {
        this.minorUnitDigits = minorUnitDigits;
    }

    /** Number of digits after the decimal point when the amount is shown to a person. */
    public int minorUnitDigits() {
        return minorUnitDigits;
    }

    /**
     * Parses a 3-letter code such as {@code "VND"}.
     *
     * @throws IllegalArgumentException if the code is null or not a supported currency
     */
    public static CurrencyCode parse(String code) {
        if (code == null) {
            throw new IllegalArgumentException("Currency code is required");
        }
        for (CurrencyCode candidate : values()) {
            if (candidate.name().equals(code)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Unsupported currency: " + code);
    }
}
