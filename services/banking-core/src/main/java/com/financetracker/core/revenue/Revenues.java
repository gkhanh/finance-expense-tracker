package com.financetracker.core.revenue;

import com.financetracker.core.customer.CustomerClosed;
import com.financetracker.core.revenue.internal.RevenueRepository;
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

/** What customers wrote down as earned. The totals are for the report module. */
@Service
public class Revenues {

    private final RevenueRepository repository;
    private final Clock clock;

    public Revenues(RevenueRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public Revenue add(UUID userId, Revenue revenue) {
        repository.insert(userId, revenue, clock.instant());
        return revenue;
    }

    public Revenue change(UUID userId, Revenue revenue) {
        if (!repository.update(userId, revenue)) {
            throw notFound();
        }
        return revenue;
    }

    public void delete(UUID userId, UUID id) {
        if (!repository.delete(userId, id)) {
            throw notFound();
        }
    }

    public Revenue get(UUID userId, UUID id) {
        return repository.find(userId, id).orElseThrow(Revenues::notFound);
    }

    public List<Revenue> list(UUID userId, int offset, int limit) {
        return repository.list(userId, offset, limit);
    }

    /** Months without records are missing. Records after {@code until} do not count yet. */
    public Map<YearMonth, Money> totalsByMonth(UUID userId, LocalDate until) {
        return repository.totalsByMonth(userId, until);
    }

    @EventListener
    void forget(CustomerClosed closed) {
        repository.deleteAll(closed.userId());
    }

    /** The same answer for "does not exist" and "is not yours". */
    private static ApiException notFound() {
        return ApiException.notFound("revenue_not_found", "Revenue not found.");
    }
}
