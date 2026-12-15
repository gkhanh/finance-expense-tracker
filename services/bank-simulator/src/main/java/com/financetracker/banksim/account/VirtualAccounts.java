package com.financetracker.banksim.account;

import com.financetracker.banksim.config.BankProperties;
import com.financetracker.banksim.config.ChaosSettings;
import com.financetracker.banksim.statement.Statement;
import com.financetracker.banksim.web.ApiException;
import com.financetracker.banksim.web.Db;
import com.financetracker.banksim.webhook.Webhooks;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Virtual accounts: one account number per Finance Tracker customer. Money sent to that number
 * lands in Finance Tracker's account here, and the bank reports whose it was. This is how real
 * e-wallets take bank transfers in (a "collection account" with virtual sub-accounts).
 */
@Service
public class VirtualAccounts {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Statement statement;
    private final Webhooks webhooks;
    private final ChaosSettings chaos;

    public VirtualAccounts(JdbcClient jdbc, Clock clock, Statement statement, Webhooks webhooks,
                           ChaosSettings chaos) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.statement = statement;
        this.webhooks = webhooks;
        this.chaos = chaos;
    }

    /** The same customer always gets the same number, however often this is called. */
    @Transactional
    public String accountFor(String customerRef) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = "9704" + String.format("%08d", RANDOM.nextInt(100_000_000));
            jdbc.sql("""
                            INSERT INTO virtual_accounts (account_number, customer_ref, created_at)
                            VALUES (:number, :ref, :now) ON CONFLICT DO NOTHING
                            """)
                    .param("number", candidate)
                    .param("ref", customerRef)
                    .param("now", Db.ts(clock.instant()))
                    .update();
            var existing = jdbc.sql("SELECT account_number FROM virtual_accounts WHERE customer_ref = :ref")
                    .param("ref", customerRef).query(String.class).optional();
            if (existing.isPresent()) {
                return existing.get();
            }
            // The random number was taken by another customer: try another one.
        }
        throw new IllegalStateException("Could not allocate an account number");
    }

    /** Someone outside sends money to a virtual account: a statement line and a webhook. */
    @Transactional
    public UUID receiveTransfer(String accountNumber, long amount, String senderName) {
        boolean known = jdbc.sql("SELECT COUNT(*) FROM virtual_accounts WHERE account_number = :n")
                .param("n", accountNumber).query(Long.class).single() == 1;
        if (!known) {
            throw new ApiException(HttpStatus.NOT_FOUND, "account_not_found", "No such account.");
        }
        UUID transactionId = UUID.randomUUID();
        statement.add(Statement.Direction.CREDIT, amount, "VND", senderName, accountNumber, transactionId);
        if (chaos.get().loseWebhooks()) {
            return transactionId;   // the money is here, but Finance Tracker never hears about it
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("transactionId", transactionId);
        data.put("accountNumber", accountNumber);
        data.put("amount", amount);
        data.put("currency", "VND");
        data.put("senderName", senderName);
        data.put("receivedAt", clock.instant().toString());
        webhooks.enqueue("deposit.received", data);
        return transactionId;
    }

    @RestController
    static class VirtualAccountController {

        private final VirtualAccounts accounts;
        private final BankProperties properties;

        VirtualAccountController(VirtualAccounts accounts, BankProperties properties) {
            this.accounts = accounts;
            this.properties = properties;
        }

        record AccountRequest(@NotBlank @Size(max = 64) String customerRef) {}

        record AccountResponse(String accountNumber, String bankName) {}

        record IncomingTransfer(@NotBlank String accountNumber, @NotNull @Positive Long amount,
                                @NotBlank @Size(max = 100) String senderName) {}

        record IncomingTransferResponse(UUID transactionId) {}

        @PostMapping("/v1/virtual-accounts")
        AccountResponse open(@Valid @RequestBody AccountRequest request) {
            return new AccountResponse(accounts.accountFor(request.customerRef()), properties.name());
        }

        @PostMapping("/v1/simulate/incoming-transfers")
        @ResponseStatus(HttpStatus.CREATED)
        IncomingTransferResponse incoming(@Valid @RequestBody IncomingTransfer request) {
            return new IncomingTransferResponse(
                    accounts.receiveTransfer(request.accountNumber(), request.amount(), request.senderName()));
        }
    }
}
