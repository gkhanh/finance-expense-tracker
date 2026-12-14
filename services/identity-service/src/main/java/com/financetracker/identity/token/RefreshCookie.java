package com.financetracker.identity.token;

import com.financetracker.identity.config.IdentityProperties;
import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The refresh token travels only in this cookie:
 * <ul>
 *   <li>{@code HttpOnly}: JavaScript cannot read it, so an XSS bug cannot steal it.</li>
 *   <li>{@code Secure}: never sent over plain HTTP (switchable off for local HTTP only).</li>
 *   <li>{@code SameSite=Strict}: the browser does not send it on requests started by other
 *       sites, which blocks cross-site request forgery against /refresh and /logout.</li>
 *   <li>{@code Path=/api/auth}: not sent with any other API call.</li>
 * </ul>
 * The access token is kept in memory by the web app, never in localStorage or sessionStorage.
 */
@Component
public class RefreshCookie {

    public static final String NAME = "nb_refresh";
    private static final String PATH = "/api/auth";

    private final IdentityProperties properties;

    public RefreshCookie(IdentityProperties properties) {
        this.properties = properties;
    }

    public String create(String refreshToken) {
        return build(refreshToken, properties.refreshTokenTtl()).toString();
    }

    public String clear() {
        return build("", Duration.ZERO).toString();
    }

    private ResponseCookie build(String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.cookie().secure())
                .sameSite("Strict")
                .path(PATH)
                .maxAge(maxAge)
                .build();
    }
}
