package com.financetracker.banksim;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * A fake partner bank. It exists so banking-core can be tested against the failures of a real
 * external system: slow answers, rejected payouts, duplicate and out-of-order webhooks. It runs as
 * a single instance, so its jobs need no distributed lock.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class BankSimulatorApplication {

    public static void main(String[] args) {
        SpringApplication.run(BankSimulatorApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
