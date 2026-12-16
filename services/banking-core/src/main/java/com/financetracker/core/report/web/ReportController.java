package com.financetracker.core.report.web;

import com.financetracker.core.report.internal.ReportService;
import com.financetracker.core.report.internal.ReportService.Summary;
import com.financetracker.core.report.internal.ReportService.TrendPoint;
import com.financetracker.core.shared.security.CurrentUser;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The overview page. Months are {@code 2026-12}, trends are percent against the month before. */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    public record SummaryResponse(String currency, long netBalance, String month, long monthlyIncome,
                                  double incomeTrend, long monthlyExpense, double expenseTrend) {
        static SummaryResponse of(Summary s) {
            return new SummaryResponse(s.netBalance().currency().name(), s.netBalance().amount(), s.month().toString(),
                    s.monthlyIncome().amount(), s.incomeTrend(), s.monthlyExpense().amount(), s.expenseTrend());
        }
    }

    public record TrendResponse(String month, long income, double incomeTrend, long expense, double expenseTrend) {
        static TrendResponse of(TrendPoint p) {
            return new TrendResponse(p.month().toString(), p.income().amount(), p.incomeTrend(),
                    p.expense().amount(), p.expenseTrend());
        }
    }

    public record CategoryResponse(String category, long amount) {}

    @GetMapping("/summary")
    SummaryResponse summary(@AuthenticationPrincipal Jwt jwt) {
        return SummaryResponse.of(reports.summary(CurrentUser.from(jwt).id()));
    }

    @GetMapping("/trend")
    List<TrendResponse> trend(@AuthenticationPrincipal Jwt jwt) {
        return reports.trend(CurrentUser.from(jwt).id()).stream().map(TrendResponse::of).toList();
    }

    /** All expenses by category, largest first. */
    @GetMapping("/breakdown")
    List<CategoryResponse> breakdown(@AuthenticationPrincipal Jwt jwt) {
        return reports.expensesByCategory(CurrentUser.from(jwt).id()).entrySet().stream()
                .map(total -> new CategoryResponse(total.getKey(), total.getValue().amount()))
                .toList();
    }
}
