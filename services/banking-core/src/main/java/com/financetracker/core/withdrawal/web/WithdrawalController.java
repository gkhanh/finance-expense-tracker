package com.financetracker.core.withdrawal.web;

import com.financetracker.core.shared.idempotency.IdempotentRequests;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.withdrawal.internal.WithdrawalService;
import com.financetracker.core.withdrawal.web.WithdrawalDtos.WithdrawalRequest;
import com.financetracker.core.withdrawal.web.WithdrawalDtos.WithdrawalResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WithdrawalController {

    private final WithdrawalService withdrawals;
    private final IdempotentRequests idempotent;

    public WithdrawalController(WithdrawalService withdrawals, IdempotentRequests idempotent) {
        this.withdrawals = withdrawals;
        this.idempotent = idempotent;
    }

    /**
     * 202 Accepted: the money is reserved now and paid out by the bank shortly after; the
     * status moves to COMPLETED or FAILED (with the money returned) later.
     */
    @PostMapping("/api/withdrawals")
    ResponseEntity<String> request(@AuthenticationPrincipal Jwt jwt,
                                   @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key,
                                   @Valid @RequestBody WithdrawalRequest request) {
        CurrentUser user = CurrentUser.from(jwt);
        Object claim = jwt.getClaim("mfa_at");
        Instant mfaAt = claim instanceof Number seconds ? Instant.ofEpochSecond(seconds.longValue()) : null;
        return idempotent.execute(user.id(), key, "withdrawal", request, HttpStatus.ACCEPTED,
                () -> withdrawals.request(user, mfaAt, request));
    }

    @GetMapping("/api/withdrawals")
    List<WithdrawalResponse> recent(@AuthenticationPrincipal Jwt jwt) {
        return withdrawals.recent(CurrentUser.from(jwt));
    }

    @GetMapping("/api/withdrawals/{id}")
    WithdrawalResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return withdrawals.find(CurrentUser.from(jwt), id);
    }
}
