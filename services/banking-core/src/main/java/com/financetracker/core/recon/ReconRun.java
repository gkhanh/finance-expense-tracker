package com.financetracker.core.recon;

import java.time.Instant;
import java.time.LocalDate;

/** The result of reconciling one day: both sides' movements and how many differ. Amounts in ₫. */
public record ReconRun(LocalDate businessDate, int bankLines, int ledgerEntries, long bankNet, long ledgerNet,
                       int differences, Instant finishedAt) {}
