package com.financetracker.core.recon;

import com.financetracker.core.recon.internal.ReconRepository;
import com.financetracker.core.recon.internal.ReconciliationService;
import com.financetracker.core.shared.web.ApiException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the back office can do with reconciliation. */
@Service
public class Reconciliation {

    private static final int MAX_ROWS = 100;

    private final ReconciliationService service;
    private final ReconRepository repository;
    private final Clock clock;

    public Reconciliation(ReconciliationService service, ReconRepository repository, Clock clock) {
        this.service = service;
        this.repository = repository;
        this.clock = clock;
    }

    /** Reconciles a day again. Calls the bank, so it must not run inside a transaction. */
    @Transactional(propagation = Propagation.NEVER)
    public ReconRun run(LocalDate day) {
        if (day.isAfter(service.today())) {
            throw ApiException.unprocessable("day_not_over", "This day is in the future.");
        }
        return service.run(day);
    }

    @Transactional(readOnly = true)
    public List<ReconRun> recentRuns() {
        return repository.runs(MAX_ROWS);
    }

    /** Newest first, at most 100. */
    @Transactional(readOnly = true)
    public List<ReconIssue> issues(ReconIssue.Status status) {
        return repository.issues(status, MAX_ROWS);
    }

    /** Closes an open issue. An issue somebody closed before keeps their reason: 409. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReconIssue resolve(UUID issueId, String resolution, String resolvedBy) {
        repository.find(issueId).orElseThrow(() -> ApiException.notFound("issue_not_found", "Issue not found."));
        if (!repository.resolve(issueId, resolution, resolvedBy, clock.instant())) {
            throw ApiException.conflict("issue_already_resolved", "This issue is already resolved.");
        }
        return repository.find(issueId).orElseThrow();
    }
}
