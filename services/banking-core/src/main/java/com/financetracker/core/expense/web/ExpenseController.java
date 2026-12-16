package com.financetracker.core.expense.web;

import com.financetracker.core.expense.Expense;
import com.financetracker.core.expense.Expenses;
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
@RequestMapping("/api/expenses")
public class ExpenseController {

    static final int MAX_PAGE = 100;

    private final Expenses expenses;
    private final IdempotentRequests idempotent;

    public ExpenseController(Expenses expenses, IdempotentRequests idempotent) {
        this.expenses = expenses;
        this.idempotent = idempotent;
    }

    public record ExpenseResponse(UUID id, long amount, String currency, String category, String description, LocalDate date) {
        static ExpenseResponse of(Expense expense) {
            return new ExpenseResponse(expense.id(), expense.amount().amount(), expense.amount().currency().name(),
                    expense.category(), expense.description(), expense.date());
        }
    }

    public record ExpensePage(List<ExpenseResponse> items, boolean hasMore) {}

    /**
     * Newest first. The next page starts at {@code offset} = the number of records already shown,
     * which stays right after one of them was deleted.
     */
    @GetMapping
    ExpensePage list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int offset,
                     @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_PAGE || offset < 0) {
            throw ApiException.badRequest("invalid_page",
                    "limit must be between 1 and " + MAX_PAGE + ", and offset not negative.");
        }
        // One more than asked: the extra one tells whether there is a next page.
        List<Expense> found = expenses.list(CurrentUser.from(jwt).id(), offset, limit + 1);
        return new ExpensePage(found.stream().limit(limit).map(ExpenseResponse::of).toList(), found.size() > limit);
    }

    @GetMapping("/{id}")
    ExpenseResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ExpenseResponse.of(expenses.get(CurrentUser.from(jwt).id(), id));
    }

    /** Needs an {@code Idempotency-Key}: a double click or a retry must not add it twice. */
    @PostMapping
    ResponseEntity<String> add(@AuthenticationPrincipal Jwt jwt,
                               @RequestHeader(value = IdempotentRequests.HEADER, required = false) String key,
                               @Valid @RequestBody ExpenseRequest request) {
        UUID userId = CurrentUser.from(jwt).id();
        return idempotent.execute(userId, key, "expense", request, HttpStatus.CREATED,
                () -> ExpenseResponse.of(expenses.add(userId, request.toExpense(UUID.randomUUID()))));
    }

    /** No key needed: changing it twice to the same values is the same as once. */
    @PutMapping("/{id}")
    ExpenseResponse change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody ExpenseRequest request) {
        return ExpenseResponse.of(expenses.change(CurrentUser.from(jwt).id(), request.toExpense(id)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        expenses.delete(CurrentUser.from(jwt).id(), id);
    }
}
