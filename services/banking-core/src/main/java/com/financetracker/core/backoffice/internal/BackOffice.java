package com.financetracker.core.backoffice.internal;

import com.financetracker.core.backoffice.internal.AdminActions.Action;
import com.financetracker.core.customer.Customer;
import com.financetracker.core.customer.Customers;
import com.financetracker.core.ledger.AccountStatus;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.recon.ReconIssue;
import com.financetracker.core.recon.ReconRun;
import com.financetracker.core.recon.Reconciliation;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The changes staff can make. Each writes its {@link AdminActions} row in the same transaction.
 * Nothing here moves money: a correction of the ledger stays a developer's job for now, with a
 * new entry and a review.
 */
@Service
public class BackOffice {

    public record CustomerView(UUID id, String username, AccountStatus status, long balance, String currency) {}

    private final Customers customers;
    private final Ledger ledger;
    private final Reconciliation reconciliation;
    private final AdminActions actions;

    public BackOffice(Customers customers, Ledger ledger, Reconciliation reconciliation, AdminActions actions) {
        this.customers = customers;
        this.ledger = ledger;
        this.reconciliation = reconciliation;
        this.actions = actions;
    }

    /** Not transactional as a whole: it calls the bank. The run commits first, then its record. */
    public ReconRun reconcile(CurrentUser admin, LocalDate day) {
        ReconRun run = reconciliation.run(day);
        actions.record(admin, Action.RECON_RUN, day.toString(), run.differences() + " differences");
        return run;
    }

    @Transactional
    public ReconIssue resolveIssue(CurrentUser admin, UUID issueId, String note) {
        ReconIssue issue = reconciliation.resolve(issueId, note, admin.username());
        actions.record(admin, Action.ISSUE_RESOLVED, issueId.toString(), note);
        return issue;
    }

    @Transactional(readOnly = true)
    public CustomerView findCustomer(String username) {
        return customers.findByUsername(username).map(this::view).orElseThrow(BackOffice::customerNotFound);
    }

    /**
     * Freezes or unfreezes a customer: no money leaves a frozen wallet and other customers cannot
     * send to it, bank deposits still arrive. A withdrawal requested before the freeze is still
     * paid out: its money has already left the wallet.
     *
     * <p>Setting the status it already has changes nothing and records nothing.
     */
    @Transactional
    public CustomerView changeStatus(CurrentUser admin, UUID customerId, AccountStatus status, String reason) {
        if (status == AccountStatus.CLOSED) {
            throw ApiException.unprocessable("invalid_status", "Only the customer can close an account.");
        }
        Customer customer = customers.findById(customerId).orElseThrow(BackOffice::customerNotFound);
        Wallet wallet = ledger.findWallet(customerId).orElseThrow(BackOffice::customerNotFound);
        if (ledger.lockWallets(List.of(wallet.id())).get(wallet.id()).status() == AccountStatus.CLOSED) {
            throw ApiException.conflict("account_closed", "This account is closed.");
        }
        if (ledger.changeStatus(wallet.id(), status) != status) {
            actions.record(admin, status == AccountStatus.FROZEN ? Action.CUSTOMER_FROZEN : Action.CUSTOMER_UNFROZEN,
                    customerId.toString(), reason);
        }
        return view(customer);
    }

    private CustomerView view(Customer customer) {
        Wallet wallet = ledger.findWallet(customer.userId()).orElseThrow(BackOffice::customerNotFound);
        return new CustomerView(customer.userId(), customer.username(), wallet.status(), wallet.balance().amount(),
                wallet.balance().currency().name());
    }

    private static ApiException customerNotFound() {
        return ApiException.notFound("customer_not_found", "No customer with this username.");
    }
}
