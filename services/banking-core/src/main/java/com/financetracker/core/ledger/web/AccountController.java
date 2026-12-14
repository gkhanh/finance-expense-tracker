package com.financetracker.core.ledger.web;

import com.financetracker.core.ledger.Ledger;
import com.financetracker.core.ledger.StatementLine;
import com.financetracker.core.ledger.StatementPage;
import com.financetracker.core.ledger.Wallet;
import com.financetracker.core.shared.security.CurrentUser;
import com.financetracker.core.shared.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's wallet and statement. The wallet is always found from the token's {@code sub};
 * there is no endpoint that takes an account id, so nobody can ask for someone else's.
 */
@RestController
public class AccountController {

    static final int MAX_PAGE = 100;

    private final Ledger ledger;

    public AccountController(Ledger ledger) {
        this.ledger = ledger;
    }

    public record AccountResponse(UUID id, String currency, long balance, String status) {}

    public record TransactionResponse(UUID id, UUID entryId, String type, UUID referenceId, long amount,
                                      String currency, Long balanceAfter, String description, Instant createdAt) {
        static TransactionResponse of(StatementLine line) {
            return new TransactionResponse(line.id(), line.entryId(), line.type().name(), line.referenceId(),
                    line.amount().amount(), line.amount().currency().name(),
                    line.balanceAfter() == null ? null : line.balanceAfter().amount(),
                    line.description(), line.createdAt());
        }
    }

    public record TransactionPage(List<TransactionResponse> items, String nextCursor) {}

    @GetMapping("/api/accounts/me")
    AccountResponse me(@AuthenticationPrincipal Jwt jwt) {
        Wallet wallet = wallet(jwt);
        return new AccountResponse(wallet.id(), wallet.balance().currency().name(), wallet.balance().amount(),
                wallet.status().name());
    }

    /** Newest first, keyset-paginated: pass {@code nextCursor} back as {@code cursor}. */
    @GetMapping("/api/transactions")
    TransactionPage transactions(@AuthenticationPrincipal Jwt jwt,
                                 @RequestParam(defaultValue = "20") int limit,
                                 @RequestParam(required = false) String cursor) {
        if (limit < 1 || limit > MAX_PAGE) {
            throw ApiException.badRequest("invalid_limit", "limit must be between 1 and " + MAX_PAGE + ".");
        }
        Wallet wallet = wallet(jwt);
        StatementPage page;
        try {
            page = ledger.statement(wallet.id(), cursor, limit);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_cursor", "The cursor is not valid. Start from the first page.");
        }
        return new TransactionPage(page.items().stream().map(TransactionResponse::of).toList(), page.nextCursor());
    }

    /** 404 (not 403) for someone else's line: whether it exists is none of the caller's business. */
    @GetMapping("/api/transactions/{id}")
    TransactionResponse transaction(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ledger.statementLine(wallet(jwt).id(), id)
                .map(TransactionResponse::of)
                .orElseThrow(() -> ApiException.notFound("transaction_not_found", "Transaction not found."));
    }

    private Wallet wallet(Jwt jwt) {
        return ledger.findWallet(CurrentUser.from(jwt).id())
                .orElseThrow(() -> ApiException.notFound("account_not_ready",
                        "Your account is being set up. Try again in a moment."));
    }
}
