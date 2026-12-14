package com.financetracker.identity.mfa;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class TotpServiceTest {

    /** RFC 6238 appendix B test secret "12345678901234567890" in Base32. */
    private static final String RFC_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    private final TotpService totp = new TotpService();

    @Test
    void matchesTheRfc6238TestVectors() {
        // RFC 6238 lists 8-digit codes (94287082, 07081804, 14050471, 89005924); apps show the
        // last 6 digits, which is the same truncation with modulus 10^6 instead of 10^8.
        assertThat(totp.codeAt(RFC_SECRET, Instant.ofEpochSecond(59))).isEqualTo("287082");
        assertThat(totp.codeAt(RFC_SECRET, Instant.ofEpochSecond(1111111109))).isEqualTo("081804");
        assertThat(totp.codeAt(RFC_SECRET, Instant.ofEpochSecond(1111111111))).isEqualTo("050471");
        assertThat(totp.codeAt(RFC_SECRET, Instant.ofEpochSecond(1234567890))).isEqualTo("005924");
    }

    @Test
    void acceptsOneStepOfClockDriftEitherWay() {
        String secret = totp.newSecret();
        Instant now = Instant.parse("2026-12-01T10:00:15Z");
        long step = now.toEpochMilli() / TotpService.STEP_MILLIS;

        assertThat(totp.matchingStep(secret, totp.codeAt(secret, now), now)).isEqualTo(OptionalLong.of(step));
        assertThat(totp.matchingStep(secret, totp.codeAt(secret, now.minusSeconds(30)), now))
                .isEqualTo(OptionalLong.of(step - 1));
        assertThat(totp.matchingStep(secret, totp.codeAt(secret, now.plusSeconds(30)), now))
                .isEqualTo(OptionalLong.of(step + 1));
    }

    @Test
    void rejectsCodesOutsideTheWindow() {
        String secret = totp.newSecret();
        Instant now = Instant.parse("2026-12-01T10:00:15Z");
        String twoStepsOld = totp.codeAt(secret, now.minusSeconds(60));
        // Skip the rare case where the old code happens to equal a code inside the window.
        boolean collides = twoStepsOld.equals(totp.codeAt(secret, now))
                || twoStepsOld.equals(totp.codeAt(secret, now.minusSeconds(30)))
                || twoStepsOld.equals(totp.codeAt(secret, now.plusSeconds(30)));

        if (!collides) {
            assertThat(totp.matchingStep(secret, twoStepsOld, now)).isEmpty();
        }
    }

    @Test
    void rejectsMalformedCodes() {
        String secret = totp.newSecret();
        Instant now = Instant.now();
        assertThat(totp.matchingStep(secret, null, now)).isEmpty();
        assertThat(totp.matchingStep(secret, "12345", now)).isEmpty();
        assertThat(totp.matchingStep(secret, "abcdef", now)).isEmpty();
    }

    @Test
    void otpauthUrlEncodesTheAccountName() {
        assertThat(totp.otpauthUrl("alice smith", "SECRET"))
                .isEqualTo("otpauth://totp/Finance%20Tracker%3Aalice%20smith?secret=SECRET&issuer=Finance%20Tracker"
                        + "&algorithm=SHA1&digits=6&period=30");
    }
}
