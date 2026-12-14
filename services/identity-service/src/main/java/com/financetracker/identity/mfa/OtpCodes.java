package com.financetracker.identity.mfa;

import com.financetracker.identity.config.IdentityProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Generates and hashes the 6-digit codes sent by email (2FA and password reset).
 *
 * <ul>
 *   <li><b>SecureRandom</b>, not {@code java.util.Random}: Random is predictable from a few
 *       outputs (old bug #4). The old code also used {@code nextInt(999999)}, which never
 *       produced 999999.</li>
 *   <li><b>HMAC with a pepper</b>, not plain SHA-256: there are only 10^6 codes, so a plain
 *       hash is reversed instantly. The pepper is a server secret outside the database.</li>
 *   <li><b>Bound to the challenge id</b>: the HMAC covers {@code challengeId:code}, so a code
 *       only works for the challenge it was sent for, i.e. for one user (old bug #4).</li>
 *   <li><b>Constant-time comparison</b>: response timing does not reveal how many characters
 *       matched.</li>
 * </ul>
 */
@Component
public class OtpCodes {

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec pepper;

    public OtpCodes(IdentityProperties properties) {
        this.pepper = new SecretKeySpec(
                properties.security().otpPepper().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** A uniformly random code from 000000 to 999999. */
    public String newCode() {
        return String.format("%06d", random.nextInt(1_000_000));
    }

    public String hash(UUID challengeId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(pepper);
            return HexFormat.of().formatHex(mac.doFinal((challengeId + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean matches(UUID challengeId, String code, String expectedHash) {
        if (expectedHash == null || code == null) {
            return false;
        }
        byte[] actual = hash(challengeId, code).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(actual, expectedHash.getBytes(StandardCharsets.US_ASCII));
    }
}
