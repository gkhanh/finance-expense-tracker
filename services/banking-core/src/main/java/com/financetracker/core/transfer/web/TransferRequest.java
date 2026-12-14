package com.financetracker.core.transfer.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/transfers}. Who sends is never in the body: it is the token's {@code sub}.
 *
 * @param amount in minor units of {@code currency} (for VND, whole đồng)
 */
public record TransferRequest(
        @NotBlank @Size(max = 64) String toUsername,
        @NotNull @Positive Long amount,
        @NotBlank @Pattern(regexp = "VND", message = "only VND is supported") String currency,
        @Size(max = 140) @Pattern(regexp = "[^\\p{Cntrl}]*", message = "must not contain control characters")
        String note) {}
