package com.financetracker.core.closure.internal;

import com.financetracker.core.closure.ClosureEvents.AccountClosed;
import com.financetracker.core.ledger.AccountClosedException;
import com.financetracker.core.ledger.AccountStatus;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.shared.messaging.MessagingConfig;
import com.financetracker.core.shared.outbox.OutboxWriter;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.security.StepUp;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.withdrawal.OpenWithdrawals;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step 1 of closing an account, a saga over two services (docs/design/M4.md, slice 6).
 *
 * <p>banking-core goes first because it is the only one that can say no: there must be no money
 * left and none on its way. Everything after this step (erasing personal data in
 * identity-service, then here and in notification-service) can only be late, never refused, so
 * the saga needs no compensation.
 */
@Service
public class ClosureService {

    public record ClosedAccount(AccountStatus status, Instant closedAt) {}

    private final Ledger ledger;
    private final OpenWithdrawals withdrawals;
    private final OutboxWriter outbox;
    private final StepUp stepUp;
    private final Clock clock;

    public ClosureService(Ledger ledger, OpenWithdrawals withdrawals, OutboxWriter outbox, StepUp stepUp, Clock clock) {
        this.ledger = ledger;
        this.withdrawals = withdrawals;
        this.outbox = outbox;
        this.stepUp = stepUp;
        this.clock = clock;
    }

    /**
     * The conditions are checked under the wallet lock. Every transfer, deposit and withdrawal
     * takes the same lock, so nothing can start between the check and the change.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ClosedAccount close(CurrentUser user) {
        // Closing cannot be undone, so it needs a fresh second factor whatever the balance.
        stepUp.require(user);
        Wallet found = ledger.findWallet(user.id()).orElseThrow(() -> ApiException.conflict("account_not_ready",
                "Your account is being set up. Try again in a moment."));
        Wallet wallet = ledger.lockWallets(List.of(found.id())).get(found.id());
        switch (wallet.status()) {
            case CLOSED -> throw new AccountClosedException();
            // Otherwise a customer under investigation could erase their own traces.
            case FROZEN -> throw ApiException.unprocessable("account_frozen", "A frozen account cannot be closed.");
            case ACTIVE -> { }
        }
        if (!wallet.balance().isZero()) {
            throw ApiException.unprocessable("balance_not_zero",
                    "Send or withdraw the " + wallet.balance() + " in your account first.");
        }
        if (withdrawals.existFor(user.id())) {
            throw ApiException.unprocessable("withdrawal_in_progress",
                    "A withdrawal is still on its way. Its money would come back here if the bank refuses it.");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ledger.changeStatus(wallet.id(), AccountStatus.CLOSED);
        outbox.write(MessagingConfig.BANKING_EVENTS, user.id().toString(), AccountClosed.TYPE,
                new AccountClosed(user.id(), now));
        return new ClosedAccount(AccountStatus.CLOSED, now);
    }
}
