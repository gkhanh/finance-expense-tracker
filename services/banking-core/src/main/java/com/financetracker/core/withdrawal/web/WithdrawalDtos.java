package com.financetracker.core.withdrawal.web;

import com.financetracker.core.withdrawal.internal.WithdrawalRepository.Withdrawal;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class WithdrawalDtos {

    private WithdrawalDtos() {}

    /** The customer types the destination account each time (saved beneficiaries are out of scope). */
    public record WithdrawalRequest(@NotNull @Positive Long amount,
                                    @NotBlank @Pattern(regexp = "\\d{6,20}", message = "must be 6 to 20 digits")
                                    String beneficiaryAccount,
                                    @NotBlank @Size(max = 100) String beneficiaryName) {}

    /**
     * @param balance the wallet balance right after the money was reserved; only in the answer
     *                to the request itself
     */
    public record WithdrawalResponse(UUID id, String status, long amount, String currency, String beneficiaryAccount,
                                     String beneficiaryName, String failureReason, Instant createdAt,
                                     Instant updatedAt, Long balance) {

        public static WithdrawalResponse from(Withdrawal w, Long balance) {
            return new WithdrawalResponse(w.id(), w.status().name(), w.amount(), w.currency(), w.beneficiaryAccount(),
                    w.beneficiaryName(), w.failureReason(), w.createdAt(), w.updatedAt(), balance);
        }
    }
}
