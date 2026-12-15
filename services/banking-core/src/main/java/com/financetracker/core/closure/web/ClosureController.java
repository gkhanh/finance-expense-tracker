package com.financetracker.core.closure.web;

import com.financetracker.core.closure.internal.ClosureService;
import com.financetracker.core.shared.idempotency.IdempotentRequests;
import com.financetracker.core.shared.security.CurrentUser;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClosureController {

    private final ClosureService closure;
    private final IdempotentRequests idempotent;

    public ClosureController(ClosureService closure, IdempotentRequests idempotent) {
        this.closure = closure;
        this.idempotent = idempotent;
    }

    /** Closes the customer's own account for good. 403 step_up_required without a fresh second factor. */
    @PostMapping("/api/accounts/me/closure")
    ResponseEntity<String> close(@AuthenticationPrincipal Jwt jwt,
                                 @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key) {
        CurrentUser user = CurrentUser.from(jwt);
        return idempotent.execute(user.id(), key, "closure", Map.of(), HttpStatus.OK, () -> closure.close(user));
    }
}
