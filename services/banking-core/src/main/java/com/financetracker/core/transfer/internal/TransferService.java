package com.financetracker.core.transfer.internal;

import com.financetracker.core.customer.Customer;
import com.financetracker.core.customer.Customers;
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
import com.financetracker.core.shared.security.StepUp;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.transfer.TransferEvents.TransferCompleted;
import com.financetracker.core.transfer.internal.TransferRepository.TransferRow;
import com.financetracker.core.transfer.web.TransferRequest;
import com.financetracker.core.transfer.web.TransferResponse;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * P2P transfers: instant and final, between two customers' wallets.
 *
 * <p>Everything happens in one database transaction, opened by the idempotency layer around
 * this call: the idempotency key, the wallet locks, the journal entry, the transfer row and
 * the outbox event commit together or not at all. See docs/design/M2.md for the steps.
 */
@Service
public class TransferService {

    static final String SENT = "SENT";
    static final String RECEIVED = "RECEIVED";
    static final String COMPLETED = "COMPLETED";

    private final Customers customers;
    private final Ledger ledger;
    private final TransferRepository transfers;
    private final OutboxWriter outbox;
    private final StepUp stepUp;
    private final CoreProperties.Limits limits;
    private final Clock clock;

    public TransferService(Customers customers, Ledger ledger, TransferRepository transfers, OutboxWriter outbox,
                           StepUp stepUp, CoreProperties properties, Clock clock) {
        this.customers = customers;
        this.ledger = ledger;
        this.transfers = transfers;
        this.outbox = outbox;
        this.stepUp = stepUp;
        this.limits = properties.limits();
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public TransferResponse send(CurrentUser user, TransferRequest request) {
        Money amount = Money.vnd(request.amount());
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();

        Customer sender = customers.findById(user.id()).orElseThrow(TransferService::accountNotReady);
        Wallet senderWallet = ledger.findWallet(sender.userId()).orElseThrow(TransferService::accountNotReady);
        Customer recipient = customers.findByUsername(request.toUsername())
                .orElseThrow(TransferService::recipientNotFound);
        if (recipient.userId().equals(sender.userId())) {
            throw ApiException.unprocessable("self_transfer", "You cannot send money to yourself.");
        }
        Wallet recipientWallet = ledger.findWallet(recipient.userId()).orElseThrow(TransferService::recipientNotFound);
        if (amount.isLessThan(limits.min()) || amount.isGreaterThan(limits.max())) {
            throw ApiException.unprocessable("amount_out_of_range",
                    "A transfer must be between " + limits.min() + " and " + limits.max() + ".");
        }

        stepUp.requireForAmount(user, amount);

        // From here on both wallets are locked (in a fixed order) until the transaction ends, so
        // the daily total and the balance cannot change under us.
        Map<UUID, Wallet> locked = ledger.lockWallets(List.of(senderWallet.id(), recipientWallet.id()));
        if (!locked.get(senderWallet.id()).isActive()) {
            throw ApiException.unprocessable("account_frozen", "Your account cannot send money right now.");
        }
        if (!locked.get(recipientWallet.id()).isActive()) {
            throw ApiException.unprocessable("recipient_unavailable", "This customer cannot receive money right now.");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Money sentToday = transfers.sentSince(sender.userId(), startOfDay(now), amount.currency());
        if (sentToday.plus(amount).isGreaterThan(limits.daily())) {
            throw ApiException.unprocessable("daily_limit_exceeded",
                    "This would exceed your daily limit of " + limits.daily() + ".");
        }

        UUID transferId = UUID.randomUUID();
        String suffix = note == null ? "" : " · " + note;
        PostedEntry entry;
        try {
            entry = ledger.post(EntryType.P2P_TRANSFER, transferId, List.of(
                    Leg.debit(senderWallet.id(), amount, "To @" + recipient.username() + suffix),
                    Leg.credit(recipientWallet.id(), amount, "From @" + sender.username() + suffix)));
        } catch (InsufficientFundsException e) {
            throw ApiException.unprocessable("insufficient_funds", "Your balance is too low for this transfer.");
        }

        transfers.insert(new TransferRow(transferId, sender.userId(), recipient.userId(), amount, note,
                entry.entryId(), entry.postedAt()));
        outbox.write(MessagingConfig.BANKING_EVENTS, sender.userId().toString(), TransferCompleted.TYPE,
                new TransferCompleted(transferId, sender.userId(), sender.username(), recipient.userId(),
                        recipient.username(), amount.amount(), amount.currency().name(), entry.postedAt()));

        return new TransferResponse(transferId, SENT, sender.username(), recipient.username(), amount.amount(),
                amount.currency().name(), note, COMPLETED, entry.postedAt(),
                entry.balanceOf(senderWallet.id()).amount());
    }

    /** Only the sender or the recipient may see a transfer; anyone else gets 404. */
    @Transactional(readOnly = true)
    public TransferResponse find(CurrentUser user, UUID transferId) {
        TransferRow t = transfers.findById(transferId)
                .filter(row -> row.senderId().equals(user.id()) || row.recipientId().equals(user.id()))
                .orElseThrow(() -> ApiException.notFound("transfer_not_found", "Transfer not found."));
        Map<UUID, Customer> parties = customers.findByIds(List.of(t.senderId(), t.recipientId()));
        return new TransferResponse(t.id(), t.senderId().equals(user.id()) ? SENT : RECEIVED,
                username(parties, t.senderId()), username(parties, t.recipientId()), t.amount().amount(),
                t.amount().currency().name(), t.note(), COMPLETED, t.createdAt(), null);
    }

    /** "Today" starts at midnight in the bank's time zone (Vietnam), not in UTC. */
    private Instant startOfDay(Instant now) {
        return now.atZone(limits.zone()).toLocalDate().atStartOfDay(limits.zone()).toInstant();
    }

    private static String username(Map<UUID, Customer> parties, UUID id) {
        Customer customer = parties.get(id);
        return customer == null ? null : customer.username();
    }

    private static ApiException accountNotReady() {
        return ApiException.conflict("account_not_ready", "Your account is being set up. Try again in a moment.");
    }

    private static ApiException recipientNotFound() {
        return ApiException.notFound("recipient_not_found", "No customer with this username.");
    }
}
