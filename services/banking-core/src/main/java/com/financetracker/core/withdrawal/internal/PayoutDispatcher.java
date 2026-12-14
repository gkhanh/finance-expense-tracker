package com.financetracker.core.withdrawal.internal;

import com.financetracker.core.bank.BankClient;
import com.financetracker.core.bank.BankClient.PayoutAnswer;
import com.financetracker.core.bank.BankClient.PayoutRequest;
import com.financetracker.core.bank.BankClient.BankUnavailableException;
import com.financetracker.core.bank.BankWebhookHandler;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.withdrawal.internal.WithdrawalRepository.Withdrawal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Drives withdrawals through the bank: sends due payouts, applies the bank's webhooks, and asks
 * the bank about withdrawals whose webhook never came.
 *
 * <p>The rule that prevents double payouts: the payout's idempotency key is the withdrawal id,
 * on every attempt. If the bank created the payout but its answer was lost (timeout), the next
 * attempt gets the same payout back instead of a second one.
 */
@Component
public class PayoutDispatcher implements BankWebhookHandler {

    private static final Logger log = LoggerFactory.getLogger(PayoutDispatcher.class);
    private static final int BATCH = 20;

    private final WithdrawalRepository withdrawals;
    private final WithdrawalService service;
    private final BankClient bank;
    private final Duration stuckAfter;
    private final Clock clock;

    public PayoutDispatcher(WithdrawalRepository withdrawals, WithdrawalService service, BankClient bank,
                            CoreProperties properties, Clock clock) {
        this.withdrawals = withdrawals;
        this.service = service;
        this.bank = bank;
        this.stuckAfter = properties.withdrawals().stuckAfter();
        this.clock = clock;
    }

    /**
     * One round: claim (and commit) the due rows first, then call the bank with no transaction
     * open. Returns how many withdrawals were sent.
     */
    public int dispatchDue() {
        List<Withdrawal> due = withdrawals.claimDue(clock.instant(), BATCH);
        for (Withdrawal w : due) {
            PayoutAnswer answer = bank.createPayout(w.id().toString(), new PayoutRequest(w.amount(), w.currency(),
                    w.beneficiaryAccount(), w.beneficiaryName(), w.id().toString()));
            switch (answer.outcome()) {
                case ACCEPTED -> service.markSent(w.id(), answer.payout().id());
                case REJECTED -> service.fail(w.id(), null, "Rejected by the bank (" + answer.detail() + ")");
                case UNKNOWN -> log.warn("Payout for withdrawal {} not confirmed (attempt {}, {}); will retry",
                        w.id(), w.attempts(), answer.detail());
            }
        }
        return due.size();
    }

    /**
     * Withdrawals SENT for longer than {@code stuckAfter}: the webhook may be lost (or the
     * bank's retries are still backing off). Ask the bank and apply its answer.
     */
    public int resolveStuck() {
        List<Withdrawal> stuck = withdrawals.findSentBefore(clock.instant().minus(stuckAfter), BATCH);
        for (Withdrawal w : stuck) {
            try {
                var payout = bank.findPayout(w.bankPayoutId());
                if (payout.isEmpty()) {
                    log.error("Bank does not know payout {} of withdrawal {}", w.bankPayoutId(), w.id());
                    withdrawals.touch(w.id(), clock.instant());
                    continue;
                }
                switch (payout.get().status()) {
                    case "SETTLED" -> service.complete(w.id(), w.bankPayoutId());
                    case "FAILED" -> service.fail(w.id(), w.bankPayoutId(), payout.get().failureReason());
                    default -> withdrawals.touch(w.id(), clock.instant());
                }
            } catch (BankUnavailableException e) {
                log.warn("Could not check stuck withdrawal {}: {}", w.id(), e.getMessage());
            }
        }
        return stuck.size();
    }

    @Override
    public Set<String> types() {
        return Set.of("payout.settled", "payout.failed");
    }

    /** Runs in the webhook's inbox transaction; complete/fail join it. */
    @Override
    public void handle(String type, JsonNode data) {
        UUID withdrawalId;
        try {
            withdrawalId = UUID.fromString(data.path("reference").asString());
        } catch (IllegalArgumentException e) {
            log.error("Payout webhook with a reference that is not ours: {}", data);
            return;
        }
        UUID payoutId = UUID.fromString(data.path("payoutId").asString());
        if (type.equals("payout.settled")) {
            service.complete(withdrawalId, payoutId);
        } else {
            String reason = data.path("failureReason").isString() ? data.path("failureReason").asString() : null;
            service.fail(withdrawalId, payoutId, reason);
        }
    }
}
