package com.financetracker.identity.mfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.identity.support.TestProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private final SecretCipher cipher = new SecretCipher(TestProperties.defaults());

    @Test
    void roundTrips() {
        assertThat(cipher.decrypt(cipher.encrypt("JBSWY3DPEHPK3PXP"))).isEqualTo("JBSWY3DPEHPK3PXP");
    }

    @Test
    void sameSecretEncryptsDifferentlyEachTime() {
        // A random IV per encryption: equal ciphertexts would reveal users sharing a secret.
        assertThat(cipher.encrypt("JBSWY3DPEHPK3PXP")).isNotEqualTo(cipher.encrypt("JBSWY3DPEHPK3PXP"));
    }

    @Test
    void tamperedCiphertextIsRejected() {
        byte[] bytes = Base64.getDecoder().decode(cipher.encrypt("JBSWY3DPEHPK3PXP"));
        bytes[bytes.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(bytes)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anotherKeyCannotDecrypt() {
        String otherKey = Base64.getEncoder().encodeToString(new byte[] {
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});
        SecretCipher other = new SecretCipher(TestProperties.withSecurity(TestProperties.PEPPER, otherKey));

        assertThatThrownBy(() -> other.decrypt(cipher.encrypt("JBSWY3DPEHPK3PXP")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keyMustBe256Bits() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new SecretCipher(TestProperties.withSecurity(TestProperties.PEPPER, shortKey)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }
}
