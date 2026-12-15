package com.financetracker.core.withdrawal;

import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.withdrawal.internal.WithdrawalRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read API of the withdrawal module, for the back office and for closing an account. */
@Service
public class OpenWithdrawals {

    /** A payout that failed this often is not a short hiccup of the bank. */
    private static final int MANY_ATTEMPTS = 3;
    private static final int MAX_ROWS = 100;

    /** @param attempts how often we asked the bank to pay */
    public record OpenWithdrawal(UUID id, UUID userId, long amount, String currency, String status, int attempts,
                                 Instant createdAt) {}

    private final WithdrawalRepository withdrawals;
    private final CoreProperties.Withdrawals rules;
    private final Clock clock;

    public OpenWithdrawals(WithdrawalRepository withdrawals, CoreProperties properties, Clock clock) {
        this.withdrawals = withdrawals;
        this.rules = properties.withdrawals();
        this.clock = clock;
    }

    /** True while a payout of this customer is not final: its money may still come back. */
    @Transactional(readOnly = true)
    public boolean existFor(UUID userId) {
        return withdrawals.hasOpen(userId);
    }

    /** Not finished, and either old or refused by the bank again and again. Oldest first. */
    @Transactional(readOnly = true)
    public List<OpenWithdrawal> needingAttention() {
        return withdrawals.findOpen(clock.instant().minus(rules.stuckAfter()), MANY_ATTEMPTS, MAX_ROWS).stream()
                .map(w -> new OpenWithdrawal(w.id(), w.userId(), w.amount(), w.currency(), w.status().name(),
                        w.attempts(), w.createdAt()))
                .toList();
    }
}
