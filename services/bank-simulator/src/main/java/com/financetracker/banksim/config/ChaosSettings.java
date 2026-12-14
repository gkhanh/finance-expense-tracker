package com.financetracker.banksim.config;

import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The current failure injection, starting from the configured defaults and changeable at
 * runtime ({@code PUT /v1/chaos}), so a test or a demo can turn failures on and off without a
 * restart. Kept in memory: a restart goes back to the defaults.
 */
@Component
public class ChaosSettings {

    private final AtomicReference<BankProperties.Chaos> current;
    private final BankProperties.Chaos defaults;

    public ChaosSettings(BankProperties properties) {
        this.defaults = properties.chaos();
        this.current = new AtomicReference<>(defaults);
    }

    public BankProperties.Chaos get() {
        return current.get();
    }

    public void set(BankProperties.Chaos chaos) {
        current.set(chaos);
    }

    public void reset() {
        current.set(defaults);
    }

    @RestController
    static class ChaosController {

        private final ChaosSettings chaos;

        ChaosController(ChaosSettings chaos) {
            this.chaos = chaos;
        }

        @GetMapping("/v1/chaos")
        BankProperties.Chaos get() {
            return chaos.get();
        }

        @PutMapping("/v1/chaos")
        BankProperties.Chaos set(@RequestBody BankProperties.Chaos settings) {
            chaos.set(settings);
            return settings;
        }
    }
}
