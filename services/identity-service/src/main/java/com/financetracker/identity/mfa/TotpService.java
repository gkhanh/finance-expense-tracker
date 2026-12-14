package com.financetracker.identity.mfa;

import com.warrenstrange.googleauth.GoogleAuthenticator;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.OptionalLong;
import org.springframework.stereotype.Component;

/**
 * Time-based one-time passwords (RFC 6238), as used by Google Authenticator and similar apps.
 *
 * <p>A code is HMAC-SHA1(secret, time step) truncated to 6 digits, where a time step is 30 s.
 * We accept the current step and one step either side (±30 s) to tolerate clock drift, and return
 * <em>which</em> step matched, so the caller can refuse a code whose step was already used
 * (replay protection: a code shoulder-surfed or phished once cannot be used again).
 */
@Component
public class TotpService {

    static final long STEP_MILLIS = 30_000;
    private static final int DRIFT_STEPS = 1;

    private final GoogleAuthenticator authenticator = new GoogleAuthenticator();

    /** A new random Base32 secret for an authenticator app. */
    public String newSecret() {
        return authenticator.createCredentials().getKey();
    }

    /** Name the authenticator app shows next to the code. */
    static final String ISSUER = "Finance Tracker";

    /** URL encoded in the QR code the user scans. */
    public String otpauthUrl(String accountName, String secret) {
        String label = encode(ISSUER + ":" + accountName);
        return "otpauth://totp/" + label + "?secret=" + secret + "&issuer=" + encode(ISSUER)
                + "&algorithm=SHA1&digits=6&period=30";
    }

    /** URL-encodes with %20 for spaces (the otpauth format does not accept '+'). */
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Returns the time step the code is valid for, or empty if it is valid for none of the
     * accepted steps.
     */
    public OptionalLong matchingStep(String secret, String code, Instant now) {
        if (code == null || !code.matches("\\d{6}")) {
            return OptionalLong.empty();
        }
        int expected = Integer.parseInt(code);
        long currentStep = now.toEpochMilli() / STEP_MILLIS;
        for (long step = currentStep - DRIFT_STEPS; step <= currentStep + DRIFT_STEPS; step++) {
            if (authenticator.getTotpPassword(secret, step * STEP_MILLIS) == expected) {
                return OptionalLong.of(step);
            }
        }
        return OptionalLong.empty();
    }

    /** The code an authenticator app would show at {@code time}. Used by tests and the dev tools. */
    public String codeAt(String secret, Instant time) {
        return String.format("%06d", authenticator.getTotpPassword(secret, time.toEpochMilli()));
    }
}
