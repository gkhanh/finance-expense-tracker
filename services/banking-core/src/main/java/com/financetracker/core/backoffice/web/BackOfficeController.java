package com.financetracker.core.backoffice.web;

import com.financetracker.core.backoffice.internal.AdminActions;
import com.financetracker.core.backoffice.internal.AdminActions.AdminAction;
import com.financetracker.core.backoffice.internal.BackOffice;
import com.financetracker.core.backoffice.internal.BackOffice.CustomerView;
import com.financetracker.core.ledger.AccountStatus;
import com.financetracker.core.recon.ReconIssue;
import com.financetracker.core.recon.ReconRun;
import com.financetracker.core.recon.Reconciliation;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.withdrawal.OpenWithdrawals;
import com.financetracker.core.withdrawal.OpenWithdrawals.OpenWithdrawal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The staff API. Who may call what is decided in one place, {@code SecurityConfig}. The writes
 * are PUTs that set a state, so a repeated request changes nothing and needs no Idempotency-Key.
 */
@RestController
@RequestMapping("/api/admin")
public class BackOfficeController {

    private final BackOffice backOffice;
    private final Reconciliation reconciliation;
    private final OpenWithdrawals withdrawals;
    private final AdminActions actions;

    public BackOfficeController(BackOffice backOffice, Reconciliation reconciliation, OpenWithdrawals withdrawals,
                                AdminActions actions) {
        this.backOffice = backOffice;
        this.reconciliation = reconciliation;
        this.withdrawals = withdrawals;
        this.actions = actions;
    }

    public record ResolutionRequest(@NotBlank @Size(max = 500) String note) {}

    public record StatusRequest(@NotNull AccountStatus status, @NotBlank @Size(max = 500) String reason) {}

    @GetMapping("/recon/runs")
    List<ReconRun> runs() {
        return reconciliation.recentRuns();
    }

    @PutMapping("/recon/runs/{day}")
    ReconRun run(@AuthenticationPrincipal Jwt jwt, @PathVariable LocalDate day) {
        return backOffice.reconcile(CurrentUser.from(jwt), day);
    }

    @GetMapping("/recon/issues")
    List<ReconIssue> issues(@RequestParam(defaultValue = "OPEN") ReconIssue.Status status) {
        return reconciliation.issues(status);
    }

    @PutMapping("/recon/issues/{id}/resolution")
    ReconIssue resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                       @Valid @RequestBody ResolutionRequest request) {
        return backOffice.resolveIssue(CurrentUser.from(jwt), id, request.note().trim());
    }

    @GetMapping("/withdrawals/attention")
    List<OpenWithdrawal> withdrawalsNeedingAttention() {
        return withdrawals.needingAttention();
    }

    @GetMapping("/customers")
    CustomerView customer(@RequestParam String username) {
        return backOffice.findCustomer(username);
    }

    @PutMapping("/customers/{id}/status")
    CustomerView changeStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                              @Valid @RequestBody StatusRequest request) {
        return backOffice.changeStatus(CurrentUser.from(jwt), id, request.status(), request.reason().trim());
    }

    @GetMapping("/actions")
    List<AdminAction> actions() {
        return actions.recent(100);
    }
}
