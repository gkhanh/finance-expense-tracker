package com.financetracker.core.recon.internal;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** Differences between the bank and the ledger that nobody has closed yet. */
@Component
class ReconMetrics implements MeterBinder {

    private final ReconRepository repository;

    ReconMetrics(ReconRepository repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("recon.issues.open", repository, ReconRepository::countOpen)
                .description("Open reconciliation issues")
                .register(registry);
    }
}
