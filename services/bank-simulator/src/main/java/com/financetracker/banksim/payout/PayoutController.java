package com.financetracker.banksim.payout;

import com.financetracker.banksim.config.ChaosSettings;
import com.financetracker.banksim.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PayoutController {

    private final Payouts payouts;
    private final ChaosSettings chaos;

    PayoutController(Payouts payouts, ChaosSettings chaos) {
        this.payouts = payouts;
        this.chaos = chaos;
    }

    record PayoutRequest(@NotNull @Positive Long amount,
                         @NotBlank @Pattern(regexp = "VND") String currency,
                         @NotBlank @Pattern(regexp = "\\d{6,20}") String beneficiaryAccount,
                         @NotBlank @Size(max = 100) String beneficiaryName,
                         @NotBlank @Size(max = 64) String reference) {}

    /**
     * 202 Accepted: the bank has the payout, the money moves later. With the responseDelayMs
     * chaos the answer comes only after the payout is committed, so a caller that times out
     * has to retry with the same key, and gets this same payout back.
     */
    @PostMapping("/v1/payouts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Payouts.Payout create(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                          @Valid @RequestBody PayoutRequest body) throws InterruptedException {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw ApiException.badRequest("idempotency_key_required", "An Idempotency-Key header (1-64 chars) is required.");
        }
        Payouts.Payout payout = payouts.create(key, new Payouts.Request(body.amount(), body.currency(),
                body.beneficiaryAccount(), body.beneficiaryName(), body.reference()));
        long delay = chaos.get().responseDelayMs();
        if (delay > 0) {
            Thread.sleep(delay);
        }
        return payout;
    }

    @GetMapping("/v1/payouts/{id}")
    Payouts.Payout get(@PathVariable UUID id) {
        return payouts.find(id).orElseThrow(() -> ApiException.notFound("payout_not_found", "No such payout."));
    }
}
