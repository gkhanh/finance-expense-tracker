package com.financetracker.core.customer;

import java.util.UUID;

/** A customer as banking-core knows them: identity's user id and public username, nothing more. */
public record Customer(UUID userId, String username) {}
