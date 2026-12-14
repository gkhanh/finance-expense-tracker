package com.financetracker.identity.auth;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.auth.AuthDtos.ChallengeResponse;
import com.financetracker.identity.auth.AuthDtos.ChallengeStatus;
import com.financetracker.identity.auth.AuthDtos.Method;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.mfa.ChallengeRepository;
import com.financetracker.identity.mfa.ChallengeRepository.Purpose;
import com.financetracker.identity.mfa.SecretCipher;
import com.financetracker.identity.mfa.TotpService;
import com.financetracker.identity.token.SessionService;
import com.financetracker.identity.token.SessionService.Session;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens and completes login challenges. Used by both the password login and the Google login,
 * so 2FA is enforced the same way for both (old bug #3: the Google path's 2FA check could be
 * reached with just a username).
 */
@Component
public class LoginChallenges {

    private final ChallengeRepository challenges;
    private final UserRepository users;
    private final TotpService totp;
    private final SecretCipher cipher;
    private final SessionService sessions;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final Clock clock;

    public LoginChallenges(ChallengeRepository challenges, UserRepository users, TotpService totp, SecretCipher cipher,
                           SessionService sessions, AuditLog audit, IdentityProperties properties, Clock clock) {
        this.challenges = challenges;
        this.users = users;
        this.totp = totp;
        this.cipher = cipher;
        this.sessions = sessions;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Called only after the first factor succeeded (password or verified Google token). Users who
     * have not set up TOTP yet get their secret here, to scan into an authenticator app.
     */
    @Transactional
    public ChallengeResponse start(User user) {
        Instant now = clock.instant();
        UUID challengeId = UUID.randomUUID();
        challenges.insert(challengeId, user.id(), Purpose.LOGIN, now, now.plus(properties.loginChallengeTtl()), null);
        List<Method> methods = List.of(Method.TOTP, Method.EMAIL);

        if (user.totpEnabled()) {
            return new ChallengeResponse(ChallengeStatus.MFA_REQUIRED, challengeId, methods, null, null);
        }
        String secret;
        if (user.totpSecretEnc() == null) {
            secret = totp.newSecret();
            users.setTotpSecret(user.id(), cipher.encrypt(secret), now);
        } else {
            secret = cipher.decrypt(user.totpSecretEnc());
        }
        return new ChallengeResponse(ChallengeStatus.MFA_SETUP_REQUIRED, challengeId, methods,
                totp.otpauthUrl(user.username(), secret), secret);
    }

    /**
     * Finishes a challenge whose code was already verified: marks it used (exactly once, even
     * with parallel requests), turns on TOTP if this was the enrolment, and starts a session.
     */
    @Transactional
    public Session complete(User user, UUID challengeId, boolean enableTotp, String ip) {
        Instant now = clock.instant();
        if (!challenges.consume(challengeId, now)) {
            throw invalidChallenge();
        }
        if (enableTotp) {
            users.enableTotp(user.id(), now);
            audit.record(user.id(), AuditEvent.TOTP_ENABLED, ip, null);
        }
        audit.record(user.id(), AuditEvent.MFA_OK, ip, null);
        User current = users.findById(user.id()).orElseThrow();
        return sessions.start(current, now);
    }

    static ApiException invalidChallenge() {
        return ApiException.unauthorized("invalid_challenge",
                "This sign-in attempt has expired or used all its attempts. Please start again.");
    }
}
