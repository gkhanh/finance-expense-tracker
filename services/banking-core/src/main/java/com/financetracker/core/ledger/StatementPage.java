package com.financetracker.core.ledger;

import java.util.List;

/** A page of statement lines, newest first. {@code nextCursor} is null on the last page. */
public record StatementPage(List<StatementLine> items, String nextCursor) {}
