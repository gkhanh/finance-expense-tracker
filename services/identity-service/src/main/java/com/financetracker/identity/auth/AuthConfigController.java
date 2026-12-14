package com.financetracker.identity.auth;

import com.financetracker.identity.config.IdentityProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public settings the web app needs before anyone signs in. The Google client id is not a secret:
 * it is embedded in every page that shows a Google button.
 */
@RestController
public class AuthConfigController {

    private final IdentityProperties properties;

    public AuthConfigController(IdentityProperties properties) {
        this.properties = properties;
    }

    /** {@code googleClientId} is null when Google sign-in is turned off. */
    public record AuthConfig(String googleClientId) {}

    @GetMapping("/api/auth/config")
    public ResponseEntity<AuthConfig> config() {
        String clientId = properties.google().enabled() ? properties.google().clientId() : null;
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .body(new AuthConfig(clientId));
    }
}
