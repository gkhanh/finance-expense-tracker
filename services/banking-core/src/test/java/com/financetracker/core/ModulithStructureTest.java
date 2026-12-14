package com.financetracker.core;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Keeps the modular monolith modular. Fails if a module uses another module's internal
 * packages (only a module's top-level package is its API) or if modules depend on each other in
 * a cycle. Also writes the module diagram to build/spring-modulith-docs.
 */
class ModulithStructureTest {

    private final ApplicationModules modules = ApplicationModules.of(BankingCoreApplication.class);

    @Test
    void modulesRespectTheirBoundaries() {
        modules.verify();
    }

    @Test
    void writesModuleDiagrams() {
        new Documenter(modules).writeModulesAsPlantUml().writeIndividualModulesAsPlantUml();
    }
}
