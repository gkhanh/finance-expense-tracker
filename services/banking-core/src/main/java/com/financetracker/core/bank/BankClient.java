package com.financetracker.core.bank;

import com.financetracker.core.shared.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The partner bank, as banking-core sees it. Every call that creates something carries an
 * idempotency key, so a call whose answer was lost can be sent again safely.
 *
 * <p>The implementation never holds a database transaction: callers must not call it from
 * inside one (a slow bank would keep row locks and connections busy).
 */
public interface BankClient {

    VirtualAccount openVirtualAccount(String customerRef);

    /**
     * Asks the bank to pay out. Never throws for an HTTP or network problem: the answer says
     * which of the three cases happened, because each needs different handling.
     */
    PayoutAnswer createPayout(String idempotencyKey, PayoutRequest request);

    /** Empty if the bank does not know the payout. Throws {@link BankUnavailableException}. */
    Optional<Payout> findPayout(UUID payoutId);

    /** Every movement on our account at the bank in [from, to). Throws {@link BankUnavailableException}. */
    List<StatementLine> statement(Instant from, Instant to);

    /** Sandbox only: makes the bank send a transfer in, exactly as a real customer would. */
    UUID simulateIncomingTransfer(String accountNumber, long amount, String senderName);

    /**
     * One line of the bank's statement.
     *
     * @param direction     CREDIT (money in) or DEBIT (money out)
     * @param reference     deposit: the virtual account number; payout: our withdrawal id
     * @param transactionId the bank's id of the movement; null on deposit lines from before M4
     */
    record StatementLine(UUID id, String direction, long amount, String currency, String counterparty,
                         String reference, UUID transactionId, Instant createdAt) {}

    record VirtualAccount(String accountNumber, String bankName) {}

    record PayoutRequest(long amount, String currency, String beneficiaryAccount, String beneficiaryName,
                         String reference) {}

    record Payout(UUID id, String status, String failureReason) {}

    /**
     * @param outcome  ACCEPTED (2xx: the bank has the payout), REJECTED (4xx: it never will, the
     *                 same request would fail again) or UNKNOWN (timeout, 5xx, connection error:
     *                 the bank may or may not have it; retry with the same key)
     * @param payout   set when ACCEPTED
     * @param detail   the bank's error code or the exception, for logs and failure reasons
     */
    record PayoutAnswer(Outcome outcome, Payout payout, String detail) {
        public enum Outcome { ACCEPTED, REJECTED, UNKNOWN }
    }

    /** The bank did not answer, or answered with a 5xx. Reaches a client as 503, not as our bug. */
    final class BankUnavailableException extends ApiException {
        private final String detail;

        public BankUnavailableException(String detail, Throwable cause) {
            super(HttpStatus.SERVICE_UNAVAILABLE, "bank_unavailable",
                    "The bank is not answering. Please try again in a few minutes.");
            this.detail = detail;
            initCause(cause);
        }

        /** What happened, for our logs. */
        public String detail() {
            return detail;
        }
    }
}
