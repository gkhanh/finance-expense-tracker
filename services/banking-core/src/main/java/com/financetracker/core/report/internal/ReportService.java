package com.financetracker.core.report.internal;

import com.financetracker.core.expense.Expenses;
import com.financetracker.core.revenue.Revenues;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.money.CurrencyCode;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The numbers of the overview page, from the records in {@code expense} and {@code revenue}. Both
 * modules add up in the database; nothing here loads single records, however many there are.
 */
@Service
public class ReportService {

    private static final int TREND_MONTHS = 6;

    /** @param month the month that "monthly" means: the last one with records */
    public record Summary(Money netBalance, YearMonth month, Money monthlyIncome, double incomeTrend,
                          Money monthlyExpense, double expenseTrend) {}

    public record TrendPoint(YearMonth month, Money income, double incomeTrend, Money expense, double expenseTrend) {}

    private final Expenses expenses;
    private final Revenues revenues;
    private final CoreProperties properties;
    private final Clock clock;

    public ReportService(Expenses expenses, Revenues revenues, CoreProperties properties, Clock clock) {
        this.expenses = expenses;
        this.revenues = revenues;
        this.properties = properties;
        this.clock = clock;
    }

    public Summary summary(UUID userId) {
        Months months = months(userId);
        TrendPoint last = months.point(months.last());
        Money income = Money.sum(months.income().values(), CurrencyCode.VND);
        Money expense = Money.sum(months.expense().values(), CurrencyCode.VND);
        return new Summary(income.minus(expense), last.month(), last.income(), last.incomeTrend(),
                last.expense(), last.expenseTrend());
    }

    /** Six months, oldest first, ending with the last one that has records. */
    public List<TrendPoint> trend(UUID userId) {
        Months months = months(userId);
        return IntStream.rangeClosed(1, TREND_MONTHS)
                .mapToObj(i -> months.point(months.last().minusMonths(TREND_MONTHS - i)))
                .toList();
    }

    public Map<String, Money> expensesByCategory(UUID userId) {
        return expenses.totalsByCategory(userId, today());
    }

    private Months months(UUID userId) {
        LocalDate today = today();
        Map<YearMonth, Money> income = revenues.totalsByMonth(userId, today);
        Map<YearMonth, Money> expense = expenses.totalsByMonth(userId, today);
        YearMonth last = Stream.concat(income.keySet().stream(), expense.keySet().stream())
                .max(Comparator.naturalOrder())
                .orElse(YearMonth.from(today));
        return new Months(income, expense, last);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), properties.limits().zone());
    }

    private record Months(Map<YearMonth, Money> income, Map<YearMonth, Money> expense, YearMonth last) {

        TrendPoint point(YearMonth month) {
            Money in = of(income, month);
            Money out = of(expense, month);
            return new TrendPoint(month, in, growth(of(income, month.minusMonths(1)), in),
                    out, growth(of(expense, month.minusMonths(1)), out));
        }

        private static Money of(Map<YearMonth, Money> totals, YearMonth month) {
            return totals.getOrDefault(month, Money.zero(CurrencyCode.VND));
        }
    }

    /** Percent, only to look at: no amount is ever calculated from it, so a {@code double} is fine here. */
    static double growth(Money before, Money now) {
        if (before.isZero()) {
            return now.isZero() ? 0 : 100;
        }
        return now.minus(before).amount() * 100.0 / before.amount();
    }
}
