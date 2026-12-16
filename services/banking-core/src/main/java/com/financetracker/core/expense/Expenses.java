package com.financetracker.core.expense;

import com.financetracker.core.customer.CustomerClosed;
import com.financetracker.core.expense.internal.ExpenseRepository;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** What customers wrote down as spent. The totals are for the report module. */
@Service
public class Expenses {

    private final ExpenseRepository repository;
    private final Clock clock;

    public Expenses(ExpenseRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public Expense add(UUID userId, Expense expense) {
        repository.insert(userId, expense, clock.instant());
        return expense;
    }

    public Expense change(UUID userId, Expense expense) {
        if (!repository.update(userId, expense)) {
            throw notFound();
        }
        return expense;
    }

    public void delete(UUID userId, UUID id) {
        if (!repository.delete(userId, id)) {
            throw notFound();
        }
    }

    public Expense get(UUID userId, UUID id) {
        return repository.find(userId, id).orElseThrow(Expenses::notFound);
    }

    public List<Expense> list(UUID userId, int offset, int limit) {
        return repository.list(userId, offset, limit);
    }

    /** Months without records are missing. Records after {@code until} do not count yet. */
    public Map<YearMonth, Money> totalsByMonth(UUID userId, LocalDate until) {
        return repository.totalsByMonth(userId, until);
    }

    /** Of all time, largest first. */
    public Map<String, Money> totalsByCategory(UUID userId, LocalDate until) {
        return repository.totalsByCategory(userId, until);
    }

    @EventListener
    void forget(CustomerClosed closed) {
        repository.deleteAll(closed.userId());
    }

    /** The same answer for "does not exist" and "is not yours". */
    private static ApiException notFound() {
        return ApiException.notFound("expense_not_found", "Expense not found.");
    }
}
