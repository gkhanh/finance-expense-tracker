package com.neobank.identity.support;

import com.neobank.identity.config.IdentityProperties;
import com.neobank.identity.config.IdentityProperties.Limit;
import java.time.Duration;

/** {@link IdentityProperties} for plain unit tests (no Spring context). */
public final class TestProperties {

    public static final String PEPPER = "unit-test-pepper";
    /** base64 of 32 zero bytes. */
    public static final String AES_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    private TestProperties() {}

    public static IdentityProperties defaults() {
        return withSecurity(PEPPER, AES_KEY);
    }

    public static IdentityProperties withSecurity(String pepper, String aesKey) {
        Limit limit = new Limit(10, Duration.ofMinutes(15));
        return new IdentityProperties(
                "neobank-identity", "neobank",
                Duration.ofMinutes(15), Duration.ofDays(14), Duration.ofMinutes(10), Duration.ofMinutes(15),
                new IdentityProperties.Jwt(null, null, true),
                new IdentityProperties.Security(pepper, aesKey),
                new IdentityProperties.Cookie(true),
                new IdentityProperties.Google(null),
                "NeoBank <no-reply@neobank.local>",
                new IdentityProperties.Avatars("build/test-avatars"),
                new IdentityProperties.Kafka(1),
                new IdentityProperties.RateLimits(limit, limit, limit, limit, limit, limit));
    }
}
