package com.financetracker.identity.mfa;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.TestProperties;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OtpCodesTest {

    private final OtpCodes codes = new OtpCodes(TestProperties.defaults());

    @Test
    void codesAreSixDigitsAndVary() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            String code = codes.newCode();
            assertThat(code).matches("\\d{6}");
            seen.add(code);
        }
        assertThat(seen).hasSizeGreaterThan(990); // collisions are rare among 10^6 values
    }

    @Test
    void codeMatchesOnlyItsOwnChallenge() {
        UUID challenge = UUID.randomUUID();
        String hash = codes.hash(challenge, "123456");

        assertThat(codes.matches(challenge, "123456", hash)).isTrue();
        assertThat(codes.matches(challenge, "123457", hash)).isFalse();
        assertThat(codes.matches(UUID.randomUUID(), "123456", hash)).isFalse();
    }

    @Test
    void hashDependsOnThePepper() {
        UUID challenge = UUID.randomUUID();
        OtpCodes otherServer = new OtpCodes(TestProperties.withSecurity("another-pepper", TestProperties.AES_KEY));

        // Without the pepper a stolen hash cannot be checked against the 10^6 possible codes.
        assertThat(otherServer.hash(challenge, "123456")).isNotEqualTo(codes.hash(challenge, "123456"));
    }

    @Test
    void missingHashOrCodeNeverMatches() {
        UUID challenge = UUID.randomUUID();
        assertThat(codes.matches(challenge, "123456", null)).isFalse();
        assertThat(codes.matches(challenge, null, codes.hash(challenge, "123456"))).isFalse();
    }
}
