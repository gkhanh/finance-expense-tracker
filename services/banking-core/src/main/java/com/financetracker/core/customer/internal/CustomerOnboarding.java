package com.financetracker.core.customer.internal;

import com.financetracker.core.ledger.Ledger;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A new user becomes a customer with an empty VND wallet. Both rows are written in one
 * transaction (with the processed-event row, when called from the listener), and both inserts
 * are "if absent", so running it twice for the same user changes nothing.
 */
@Service
public class CustomerOnboarding {

    private final CustomerRepository customers;
    private final Ledger ledger;
    private final Clock clock;

    public CustomerOnboarding(CustomerRepository customers, Ledger ledger, Clock clock) {
        this.customers = customers;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional
    public void onboard(UUID userId, String username, Instant registeredAt) {
        customers.insertIfAbsent(userId, username, registeredAt, clock.instant());
        ledger.openWallet(userId);
    }
}
