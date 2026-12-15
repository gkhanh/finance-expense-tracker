package com.financetracker.core.withdrawal.internal;

import com.financetracker.core.withdrawal.OpenWithdrawals;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** The same list the back office shows, so the alert and the screen never disagree. */
@Component
class WithdrawalMetrics implements MeterBinder {

    private final OpenWithdrawals withdrawals;

    WithdrawalMetrics(OpenWithdrawals withdrawals) {
        this.withdrawals = withdrawals;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("withdrawals.attention", withdrawals, w -> w.needingAttention().size())
                .description("Payouts that retry or wait too long")
                .register(registry);
    }
}
