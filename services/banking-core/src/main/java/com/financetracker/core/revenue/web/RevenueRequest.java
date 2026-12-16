package com.financetracker.core.revenue.web;

import com.financetracker.core.revenue.Revenue;
import com.financetracker.money.Money;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Body for adding and changing a revenue. No id and no owner: the server chooses the first and takes
 * the second from the token.
 *
 * @param amount in whole đồng; the maximum keeps every sum far inside a {@code long}
 */
public record RevenueRequest(
        @NotNull @Positive @Max(1_000_000_000_000L) Long amount,
        @NotBlank @Size(max = 50) @Pattern(regexp = "[^\\p{Cntrl}]*", message = "must not contain control characters") String source,
        @NotNull LocalDate date) {

    /** Catches typing errors such as the year 20226. */
    @AssertTrue(message = "must be between 1970 and 2100")
    boolean isDateValid() {
        return date == null || (date.getYear() >= 1970 && date.getYear() <= 2100);
    }

    Revenue toRevenue(UUID id) {
        return new Revenue(id, Money.vnd(amount), source.strip(), date);
    }
}
