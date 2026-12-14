package com.financetracker.core.customer;

import com.financetracker.core.customer.internal.CustomerRepository;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read API of the customer module for other modules (e.g. transfer finds the recipient here).
 *
 * <p>The data is a local copy (projection) of identity-service's users, built from
 * {@code UserRegistered} events. banking-core never calls identity-service to look someone up:
 * a transfer keeps working while identity is down, and identity is not slowed down by banking
 * traffic. The price is eventual consistency: a brand-new user appears here a moment after
 * registering.
 */
@Service
public class Customers {

    private final CustomerRepository repository;

    public Customers(CustomerRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<Customer> findById(UUID userId) {
        return repository.findById(userId);
    }

    /** Case-insensitive exact match; there is deliberately no search (no directory of customers). */
    @Transactional(readOnly = true)
    public Optional<Customer> findByUsername(String username) {
        return repository.findByUsername(username.trim());
    }

    @Transactional(readOnly = true)
    public Map<UUID, Customer> findByIds(Collection<UUID> userIds) {
        return repository.findByIds(userIds);
    }
}
