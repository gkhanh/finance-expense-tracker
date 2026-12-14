package com.financetracker.core.bank;

import java.util.Optional;
import java.util.UUID;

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

    /** Sandbox only: makes the bank send a transfer in, exactly as a real customer would. */
    UUID simulateIncomingTransfer(String accountNumber, long amount, String senderName);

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

    /** The bank did not answer, or answered with a 5xx. */
    class BankUnavailableException extends RuntimeException {
        public BankUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
