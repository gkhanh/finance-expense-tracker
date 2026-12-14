package com.financetracker.banksim.config;

import com.financetracker.banksim.payout.Payouts;
import com.financetracker.banksim.webhook.Webhooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The bank's background work: settle due payouts, then deliver due webhooks. One simulator
 * instance runs, so no distributed lock is needed. Tests turn this off
 * ({@code bank.jobs.enabled=false}) and call the two steps themselves, so nothing races them.
 */
@Component
@ConditionalOnProperty(name = "bank.jobs.enabled", havingValue = "true")
class Jobs {

    private static final Logger log = LoggerFactory.getLogger(Jobs.class);

    private final Payouts payouts;
    private final Webhooks webhooks;

    Jobs(Payouts payouts, Webhooks webhooks) {
        this.payouts = payouts;
        this.webhooks = webhooks;
    }

    @Scheduled(fixedDelayString = "${bank.jobs.interval-ms}")
    void run() {
        try {
            payouts.settleDue();
            webhooks.deliverDue();
        } catch (RuntimeException e) {
            log.warn("Bank job failed, next run retries", e);
        }
    }
}
