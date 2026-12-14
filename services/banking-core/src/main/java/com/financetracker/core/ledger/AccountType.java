package com.financetracker.core.ledger;

/**
 * Kinds of ledger accounts. A customer has one wallet; the bank has one of each system account.
 *
 * <ul>
 *   <li>{@link #CUSTOMER_WALLET}: liability, money we owe one customer. Cached balance, never negative.</li>
 *   <li>{@link #BANK_SETTLEMENT}: asset, our real money at the partner bank.</li>
 *   <li>{@link #WITHDRAWALS_IN_TRANSIT}: liability, money taken from wallets for payouts the bank
 *       has not settled yet.</li>
 * </ul>
 */
public enum AccountType {
    CUSTOMER_WALLET,
    BANK_SETTLEMENT,
    WITHDRAWALS_IN_TRANSIT
}
