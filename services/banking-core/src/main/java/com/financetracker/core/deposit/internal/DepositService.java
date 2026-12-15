package com.financetracker.core.deposit.internal;

import com.financetracker.core.bank.BankClient;
import com.financetracker.core.bank.BankWebhookHandler;
import com.financetracker.core.deposit.DepositEvents.DepositReceived;
import com.financetracker.core.ledger.AccountStatus;
import com.financetracker.core.ledger.AccountType;
import com.financetracker.core.ledger.EntryType;
import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.Leg;
import com.financetracker.core.ledger.PostedEntry;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.shared.messaging.MessagingConfig;
import com.financetracker.core.shared.outbox.OutboxWriter;
import com.financetracker.core.shared.web.ApiException;
import com.financetracker.core.shared.web.Db;
import com.financetracker.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Money in: each customer gets an account number at the partner bank; a transfer to it reaches
 * us as a signed {@code deposit.received} webhook and becomes a ledger entry
 * (debit BANK_SETTLEMENT, credit the wallet).
 */
@Service
public class DepositService implements BankWebhookHandler {

    public record DepositAccount(String accountNumber, String bankName) {}

    private static final Logger log = LoggerFactory.getLogger(DepositService.class);

    private final JdbcClient jdbc;
    private final BankClient bank;
    private final Ledger ledger;
    private final OutboxWriter outbox;
    private final Clock clock;

    public DepositService(JdbcClient jdbc, BankClient bank, Ledger ledger, OutboxWriter outbox, Clock clock) {
        this.jdbc = jdbc;
        this.bank = bank;
        this.ledger = ledger;
        this.outbox = outbox;
        this.clock = clock;
    }

    /**
     * The customer's account number, opened at the bank on first use. The bank call happens
     * outside any transaction; the bank returns the same number for the same customer, so two
     * parallel first calls both store the same row (the second insert does nothing).
     */
    public DepositAccount accountFor(UUID userId) {
        Optional<DepositAccount> existing = find(userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (ledger.findWallet(userId).isEmpty()) {
            throw ApiException.conflict("account_not_ready", "Your account is being set up. Try again in a moment.");
        }
        BankClient.VirtualAccount opened = bank.openVirtualAccount(userId.toString());
        jdbc.sql("""
                        INSERT INTO virtual_accounts (user_id, account_number, bank_name, created_at)
                        VALUES (:user, :number, :bank, :now) ON CONFLICT DO NOTHING
                        """)
                .param("user", userId)
                .param("number", opened.accountNumber())
                .param("bank", opened.bankName())
                .param("now", Db.ts(clock.instant()))
                .update();
        return find(userId).orElseThrow();
    }

    private Optional<DepositAccount> find(UUID userId) {
        return jdbc.sql("SELECT account_number, bank_name FROM virtual_accounts WHERE user_id = :user")
                .param("user", userId)
                .query((rs, n) -> new DepositAccount(rs.getString("account_number"), rs.getString("bank_name")))
                .optional();
    }

    @Override
    public Set<String> types() {
        return Set.of("deposit.received");
    }

    /**
     * {@code deposit.received}: book it, or park it as UNMATCHED when the account number is
     * not ours or its wallet is closed (reconciliation shows those to a person). Runs in the webhook's inbox transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void handle(String type, JsonNode data) {
        UUID bankTransactionId = UUID.fromString(data.path("transactionId").asString());
        String accountNumber = data.path("accountNumber").asString();
        Money amount = Money.vnd(data.path("amount").asLong());
        String sender = data.path("senderName").asString("Unknown sender");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        Optional<UUID> owner = jdbc.sql("SELECT user_id FROM virtual_accounts WHERE account_number = :n")
                .param("n", accountNumber).query(UUID.class).optional();
        // Under the lock: an account that is being closed right now is either still open or closed.
        Optional<Wallet> wallet = owner.flatMap(ledger::findWallet)
                .map(found -> ledger.lockWallets(List.of(found.id())).get(found.id()))
                .filter(found -> found.status() != AccountStatus.CLOSED);
        UUID depositId = UUID.randomUUID();
        int inserted = jdbc.sql("""
                        INSERT INTO deposits (id, user_id, bank_transaction_id, account_number, amount, currency,
                                              sender_name, status, created_at)
                        VALUES (:id, :user, :tx, :account, :amount, :currency, :sender, :status, :now)
                        ON CONFLICT (bank_transaction_id) DO NOTHING
                        """)
                .param("id", depositId)
                .param("user", wallet.map(Wallet::ownerId).orElse(null))
                .param("tx", bankTransactionId)
                .param("account", accountNumber)
                .param("amount", amount.amount())
                .param("currency", amount.currency().name())
                .param("sender", truncate(sender, 140))
                .param("status", wallet.isPresent() ? "COMPLETED" : "UNMATCHED")
                .param("now", Db.ts(now))
                .update();
        if (inserted == 0) {
            // Same bank transfer under a new event id: the inbox could not catch it, this did.
            log.warn("Bank transaction {} was already booked", bankTransactionId);
            return;
        }
        if (wallet.isEmpty()) {
            log.warn("Deposit {} to unknown or closed account {} parked as UNMATCHED", bankTransactionId, accountNumber);
            return;
        }
        PostedEntry entry = ledger.post(EntryType.DEPOSIT, depositId, List.of(
                Leg.debit(ledger.systemAccount(AccountType.BANK_SETTLEMENT), amount, "Bank transfer to " + accountNumber),
                Leg.credit(wallet.get().id(), amount, "From " + sender + " (bank transfer)")));
        jdbc.sql("UPDATE deposits SET journal_entry_id = :entry WHERE id = :id")
                .param("entry", entry.entryId()).param("id", depositId).update();
        UUID userId = wallet.get().ownerId();
        outbox.write(MessagingConfig.BANKING_EVENTS, userId.toString(), DepositReceived.TYPE,
                new DepositReceived(depositId, userId, amount.amount(), amount.currency().name(), sender, entry.postedAt()));
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
