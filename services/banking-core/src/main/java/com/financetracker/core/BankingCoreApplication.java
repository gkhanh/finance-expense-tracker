package com.financetracker.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * banking-core: everything that must be atomic with money lives here, in one Postgres
 * transaction (ADR-001). It is a modular monolith: each direct sub-package is a Spring Modulith
 * module ({@code ledger}, {@code customer}, {@code transfer}, {@code sandbox}, plus the open
 * {@code shared} infrastructure module), and {@code ModulithStructureTest} fails the build if a
 * module reaches into another module's internals or modules depend on each other in a cycle.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class BankingCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(BankingCoreApplication.class, args);
    }
}
