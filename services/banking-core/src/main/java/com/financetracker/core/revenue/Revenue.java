package com.financetracker.core.revenue;

import com.financetracker.money.Money;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Money the customer earned, such as a salary, as they wrote it down. A note, not money: the
 * wallet and the ledger know nothing about it (ADR-021).
 */
public record Revenue(UUID id, Money amount, String source, LocalDate date) {}
