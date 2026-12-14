package com.financetracker.core.withdrawal.internal;

import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.InsufficientFundsException;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Leg;
import com.financetracker.core.ledger.PostedEntry;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.shared.config.CoreProperties;
import com.financetracker.core.shared.messaging.MessagingConfig;
import com.financetracker.core.shared.outbox.OutboxWriter;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.withdrawal.WithdrawalEvents.WithdrawalCompleted;
import com.financetracker.core.withdrawal.WithdrawalEvents.WithdrawalFailed;
import com.financetracker.core.withdrawal.WithdrawalEvents.WithdrawalRequested;
import com.financetracker.core.withdrawal.internal.WithdrawalRepository.Status;
import com.financetracker.core.withdrawal.internal.WithdrawalRepository.Withdrawal;
import com.financetracker.core.withdrawal.web.WithdrawalDtos.WithdrawalRequest;
import com.financetracker.core.withdrawal.web.WithdrawalDtos.WithdrawalResponse;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Money out: the withdrawal state machine and its ledger entries (docs/design/M3.md).
 *
 * <pre>
 * REQUESTED --bank 2xx--> SENT --payout.settled--> COMPLETED
 *     |                     `----payout.failed--> FAILED (money back)
 *     |--bank 4xx--> FAILED (money back)
 *     `--webhook before our 2xx was processed--> COMPLETED / FAILED
 * </pre>
 *
 * The money is reserved when the customer asks (WITHDRAWAL_RESERVED), so it cannot be spent
 * twice while the bank works. Each final transition is a conditional UPDATE that returns the row
 * only to the caller that made the change, and only that caller posts the ledger entry; the
 * {@code UNIQUE (type, reference_id)} constraint on journal entries backs this up.
 */
@Service
public class WithdrawalService {

    private static final Logger log = LoggerFactory.getLogger(WithdrawalService.class);

    private final Ledger ledger;
    private final WithdrawalRepository withdrawals;
    private final OutboxWriter outbox;
    private final CoreProperties.Withdrawals rules;
    private final Clock clock;

    public WithdrawalService(Ledger ledger, WithdrawalRepository withdrawals, OutboxWriter outbox,
                             CoreProperties properties, Clock clock) {
        this.ledger = ledger;
        this.withdrawals = withdrawals;
        this.outbox = outbox;
        this.rules = properties.withdrawals();
        this.clock = clock;
    }

    /**
     * Reserves the money and records the withdrawal; the dispatcher sends it to the bank
     * afterwards. Runs in the idempotency layer's transaction, so a retried request with the
     * same key reserves nothing more.
     *
     * @param mfaAt when the user last proved their second factor (the token's {@code mfa_at})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public WithdrawalResponse request(CurrentUser user, Instant mfaAt, WithdrawalRequest request) {
        Money amount = Money.vnd(request.amount());
        if (amount.isLessThan(rules.minAmount()) || amount.isGreaterThan(rules.maxAmount())) {
            throw ApiException.unprocessable("amount_out_of_range",
                    "A withdrawal must be between " + rules.minAmount() + " and " + rules.maxAmount() + ".");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!amount.isLessThan(rules.stepUpAmount())
                && (mfaAt == null || mfaAt.isBefore(now.minus(rules.stepUpMaxAge())))) {
            // The client asks for a code (identity's step-up), gets a fresh token and retries
            // with the same Idempotency-Key: this request was rolled back, nothing is reserved.
            throw new ApiException(HttpStatus.FORBIDDEN, "step_up_required",
                    "Confirm this withdrawal with a code from your authenticator app.");
        }
        Wallet wallet = ledger.findWallet(user.id()).orElseThrow(() -> ApiException.conflict("account_not_ready",
                "Your account is being set up. Try again in a moment."));
        Map<UUID, Wallet> locked = ledger.lockWallets(List.of(wallet.id()));
        if (!locked.get(wallet.id()).isActive()) {
            throw ApiException.unprocessable("account_frozen", "Your account cannot send money right now.");
        }

        UUID id = UUID.randomUUID();
        PostedEntry entry;
        try {
            entry = ledger.post(EntryType.WITHDRAWAL_RESERVED, id, List.of(
                    Leg.debit(wallet.id(), amount, "Withdrawal to " + request.beneficiaryName().trim()
                            + " ••" + last4(request.beneficiaryAccount())),
                    Leg.credit(ledger.systemAccount(AccountType.WITHDRAWALS_IN_TRANSIT), amount,
                            "Withdrawal " + id)));
        } catch (InsufficientFundsException e) {
            throw ApiException.unprocessable("insufficient_funds", "Your balance is too low for this withdrawal.");
        }
        Withdrawal withdrawal = new Withdrawal(id, user.id(), amount.amount(), amount.currency().name(),
                request.beneficiaryAccount(), request.beneficiaryName().trim(), Status.REQUESTED, null, 0, null,
                entry.postedAt(), entry.postedAt());
        withdrawals.insert(withdrawal);
        outbox.write(MessagingConfig.BANKING_EVENTS, user.id().toString(), WithdrawalRequested.TYPE,
                new WithdrawalRequested(id, user.id(), amount.amount(), amount.currency().name(), entry.postedAt()));
        return WithdrawalResponse.from(withdrawal, entry.balanceOf(wallet.id()).amount());
    }

    /** The bank accepted the payout. Nothing to book: the money is already in transit. */
    @Transactional
    public void markSent(UUID id, UUID payoutId) {
        if (!withdrawals.markSent(id, payoutId, clock.instant())) {
            log.info("Withdrawal {} was already final when the bank's answer arrived", id);
        }
    }

    /** The bank paid out: in transit → settlement. Idempotent: a second call does nothing. */
    @Transactional
    public void complete(UUID id, UUID payoutId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<Withdrawal> changed = withdrawals.finish(id, Status.COMPLETED, payoutId, null, now);
        if (changed.isEmpty()) {
            log.info("Withdrawal {} not completed: unknown or already final", id);
            return;
        }
        Withdrawal w = changed.get();
        Money amount = Money.vnd(w.amount());
        PostedEntry entry = ledger.post(EntryType.WITHDRAWAL_SETTLED, id, List.of(
                Leg.debit(ledger.systemAccount(AccountType.WITHDRAWALS_IN_TRANSIT), amount, "Withdrawal " + id),
                Leg.credit(ledger.systemAccount(AccountType.BANK_SETTLEMENT), amount, "Payout " + w.bankPayoutId())));
        outbox.write(MessagingConfig.BANKING_EVENTS, w.userId().toString(), WithdrawalCompleted.TYPE,
                new WithdrawalCompleted(id, w.userId(), w.amount(), w.currency(), entry.postedAt()));
    }

    /** The payout failed: in transit → back to the wallet. Idempotent: a second call does nothing. */
    @Transactional
    public void fail(UUID id, UUID payoutId, String reason) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String why = reason == null || reason.isBlank() ? "Rejected by the bank" : truncate(reason, 140);
        Optional<Withdrawal> changed = withdrawals.finish(id, Status.FAILED, payoutId, why, now);
        if (changed.isEmpty()) {
            log.info("Withdrawal {} not failed: unknown or already final", id);
            return;
        }
        Withdrawal w = changed.get();
        Money amount = Money.vnd(w.amount());
        Wallet wallet = ledger.findWallet(w.userId()).orElseThrow();
        PostedEntry entry = ledger.post(EntryType.WITHDRAWAL_REVERSED, id, List.of(
                Leg.debit(ledger.systemAccount(AccountType.WITHDRAWALS_IN_TRANSIT), amount, "Withdrawal " + id),
                Leg.credit(wallet.id(), amount, truncate("Withdrawal returned · " + why, 140))));
        outbox.write(MessagingConfig.BANKING_EVENTS, w.userId().toString(), WithdrawalFailed.TYPE,
                new WithdrawalFailed(id, w.userId(), w.amount(), w.currency(), why, entry.postedAt()));
    }

    /** Only the owner sees a withdrawal; anyone else gets 404. */
    @Transactional(readOnly = true)
    public WithdrawalResponse find(CurrentUser user, UUID id) {
        return withdrawals.findById(id)
                .filter(w -> w.userId().equals(user.id()))
                .map(w -> WithdrawalResponse.from(w, null))
                .orElseThrow(() -> ApiException.notFound("withdrawal_not_found", "Withdrawal not found."));
    }

    @Transactional(readOnly = true)
    public List<WithdrawalResponse> recent(CurrentUser user) {
        return withdrawals.findByUser(user.id(), 20).stream().map(w -> WithdrawalResponse.from(w, null)).toList();
    }

    private static String last4(String account) {
        return account.length() <= 4 ? account : account.substring(account.length() - 4);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
