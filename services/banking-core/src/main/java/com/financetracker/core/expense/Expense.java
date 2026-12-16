package com.financetracker.core.expense;

import com.financetracker.money.Money;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Something the customer bought or paid, as they wrote it down. A note, not money: the wallet and
 * the ledger know nothing about it (ADR-021).
 */
public record Expense(UUID id, Money amount, String category, String description, LocalDate date) {}
