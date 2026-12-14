package com.financetracker.core.bank;

import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Implemented by the modules that react to the bank's webhooks (deposit, withdrawal). The bank
 * module finds them as Spring beans, so it does not depend on those modules: the dependency
 * points from deposit/withdrawal to bank, never back.
 */
public interface BankWebhookHandler {

    /** The webhook types this handler takes, e.g. {@code deposit.received}. */
    Set<String> types();

    /**
     * Runs inside the transaction that also records the webhook in the inbox: either both
     * commit, or neither does and the bank sends the webhook again. Throwing makes the bank
     * retry; return normally for anything a retry would not fix (log it instead).
     *
     * @param data the webhook's {@code data} object
     */
    void handle(String type, JsonNode data);
}
