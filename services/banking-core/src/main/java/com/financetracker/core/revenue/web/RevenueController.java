package com.financetracker.core.revenue.web;

import com.financetracker.core.revenue.Revenue;
import com.financetracker.core.revenue.Revenues;
import com.financetracker.core.shared.idempotency.IdempotentRequests;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/revenues")
public class RevenueController {

    static final int MAX_PAGE = 100;

    private final Revenues revenues;
    private final IdempotentRequests idempotent;

    public RevenueController(Revenues revenues, IdempotentRequests idempotent) {
        this.revenues = revenues;
        this.idempotent = idempotent;
    }

    public record RevenueResponse(UUID id, long amount, String currency, String source, LocalDate date) {
        static RevenueResponse of(Revenue revenue) {
            return new RevenueResponse(revenue.id(), revenue.amount().amount(), revenue.amount().currency().name(),
                    revenue.source(), revenue.date());
        }
    }

    public record RevenuePage(List<RevenueResponse> items, boolean hasMore) {}

    /**
     * Newest first. The next page starts at {@code offset} = the number of records already shown,
     * which stays right after one of them was deleted.
     */
    @GetMapping
    RevenuePage list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int offset,
                     @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_PAGE || offset < 0) {
            throw ApiException.badRequest("invalid_page",
                    "limit must be between 1 and " + MAX_PAGE + ", and offset not negative.");
        }
        // One more than asked: the extra one tells whether there is a next page.
        List<Revenue> found = revenues.list(CurrentUser.from(jwt).id(), offset, limit + 1);
        return new RevenuePage(found.stream().limit(limit).map(RevenueResponse::of).toList(), found.size() > limit);
    }

    @GetMapping("/{id}")
    RevenueResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return RevenueResponse.of(revenues.get(CurrentUser.from(jwt).id(), id));
    }

    /** Needs an {@code Idempotency-Key}: a double click or a retry must not add it twice. */
    @PostMapping
    ResponseEntity<String> add(@AuthenticationPrincipal Jwt jwt,
                               @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key,
                               @Valid @RequestBody RevenueRequest request) {
        UUID userId = CurrentUser.from(jwt).id();
        return idempotent.execute(userId, key, "revenue", request, HttpStatus.CREATED,
                () -> RevenueResponse.of(revenues.add(userId, request.toRevenue(UUID.randomUUID()))));
    }

    /** No key needed: changing it twice to the same values is the same as once. */
    @PutMapping("/{id}")
    RevenueResponse change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody RevenueRequest request) {
        return RevenueResponse.of(revenues.change(CurrentUser.from(jwt).id(), request.toRevenue(id)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        revenues.delete(CurrentUser.from(jwt).id(), id);
    }
}
