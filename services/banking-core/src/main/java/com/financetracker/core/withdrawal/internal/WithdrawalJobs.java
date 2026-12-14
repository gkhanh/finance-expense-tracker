package com.financetracker.core.withdrawal.internal;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The schedule of the payout dispatcher and the stuck-withdrawal check. ShedLock makes one
 * instance run each job at a time when banking-core is scaled out (SKIP LOCKED would already
 * prevent double claims; the lock just avoids useless parallel rounds). Integration tests turn
 * this bean off and call {@link PayoutDispatcher} themselves, so nothing races the test.
 */
@Component
@ConditionalOnBooleanProperty("banking.withdrawals.jobs-enabled")
class WithdrawalJobs {

    private static final Logger log = LoggerFactory.getLogger(WithdrawalJobs.class);

    private final PayoutDispatcher dispatcher;

    WithdrawalJobs(PayoutDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${banking.withdrawals.dispatch-interval-ms}")
    @SchedulerLock(name = "core-payout-dispatcher", lockAtMostFor = "PT1M")
    void dispatch() {
        try {
            dispatcher.dispatchDue();
        } catch (RuntimeException e) {
            log.error("Payout dispatch failed; next round retries", e);
        }
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "core-stuck-withdrawals", lockAtMostFor = "PT5M")
    void resolveStuck() {
        try {
            dispatcher.resolveStuck();
        } catch (RuntimeException e) {
            log.error("Stuck-withdrawal check failed; next round retries", e);
        }
    }
}
