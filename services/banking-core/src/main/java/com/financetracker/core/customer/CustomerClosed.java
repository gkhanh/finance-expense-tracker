package com.financetracker.core.customer;

import java.util.UUID;

/**
 * The customer closed their account and must be forgotten. Published inside the transaction that
 * erases the name: a module that keeps personal data listens with {@code @EventListener} and deletes
 * it in the same transaction, so all of it goes or none.
 */
public record CustomerClosed(UUID userId) {}
