package com.financetracker.core.transfer.web;

import com.financetracker.core.shared.idempotency.IdempotentRequests;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.transfer.internal.TransferService;
import jakarta.validation.Valid;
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
public class TransferController {

    private final TransferService transfers;
    private final IdempotentRequests idempotent;

    public TransferController(TransferService transfers, IdempotentRequests idempotent) {
        this.transfers = transfers;
        this.idempotent = idempotent;
    }

    /**
     * Sends money. The {@code Idempotency-Key} header is required: a retry with the same key
     * returns the first response instead of sending again.
     */
    @PostMapping("/api/transfers")
    ResponseEntity<String> send(@AuthenticationPrincipal Jwt jwt,
                                @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key,
                                @Valid @RequestBody TransferRequest request) {
        CurrentUser user = CurrentUser.from(jwt);
        return idempotent.execute(user.id(), key, "transfer", request, HttpStatus.CREATED,
                () -> transfers.send(user, request));
    }

    @GetMapping("/api/transfers/{id}")
    TransferResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return transfers.find(CurrentUser.from(jwt), id);
    }
}
