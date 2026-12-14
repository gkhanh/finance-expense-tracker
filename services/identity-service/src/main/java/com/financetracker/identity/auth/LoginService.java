package com.financetracker.identity.auth;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.auth.AuthDtos.ChallengeResponse;
import com.financetracker.identity.auth.AuthDtos.EmailCodeRequest;
import com.financetracker.identity.auth.AuthDtos.LoginRequest;
import com.financetracker.identity.auth.AuthDtos.VerifyRequest;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.mail.Mailer;
import com.financetracker.identity.mfa.ChallengeRepository;
import com.financetracker.identity.mfa.ChallengeRepository.Attempt;
import com.financetracker.identity.mfa.ChallengeRepository.Purpose;
import com.financetracker.identity.mfa.OtpCodes;
import com.financetracker.identity.mfa.SecretCipher;
import com.financetracker.identity.mfa.TotpService;
import com.financetracker.identity.ratelimit.RateLimiter;
import com.financetracker.identity.token.SessionService.Session;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Password login with mandatory 2FA.
 *
 * <p>Step 1 ({@link #passwordStep}) checks the password and opens a challenge. Step 2
 * ({@link #verify}) completes it with a TOTP or emailed code. The challenge id is the only link
 * between the steps: no username is ever trusted in step 2.
 *
 * <p>Failure paths run outside transactions on purpose, so their audit rows and used-up attempts
 * are committed even though the request fails.
 */
@Service
public class LoginService {

    static final int MAX_EMAIL_CODES_PER_CHALLENGE = 3;

    private final UserRepository users;
    private final ChallengeRepository challenges;
    private final LoginChallenges loginChallenges;
    private final TotpService totp;
    private final SecretCipher cipher;
    private final OtpCodes otpCodes;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final Clock clock;
    /** Checked when the user does not exist, so that case takes as long as a wrong password. */
    private final String dummyHash;

    public LoginService(UserRepository users, ChallengeRepository challenges, LoginChallenges loginChallenges,
                        TotpService totp, SecretCipher cipher, OtpCodes otpCodes, Mailer mailer,
                        RateLimiter rateLimiter, PasswordEncoder passwordEncoder, AuditLog audit,
                        IdentityProperties properties, Clock clock) {
        this.users = users;
        this.challenges = challenges;
        this.loginChallenges = loginChallenges;
        this.totp = totp;
        this.cipher = cipher;
        this.otpCodes = otpCodes;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public ChallengeResponse passwordStep(LoginRequest request, String ip) {
        rateLimiter.check("login-ip", ip, properties.rateLimits().loginPerIp());
        rateLimiter.check("login-account", request.login().trim(), properties.rateLimits().loginPerAccount());

        Optional<User> found = users.findByLogin(request.login().trim());
        String hash = found.map(User::passwordHash).orElse(null);
        // Always run bcrypt, even for unknown users, so response time does not reveal who exists.
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash != null ? hash : dummyHash);

        if (hash == null || !passwordMatches || !found.get().isActive()) {
            audit.record(found.map(User::id).orElse(null), AuditEvent.LOGIN_PASSWORD_FAILED, ip, null);
            throw ApiException.unauthorized("invalid_credentials", "Invalid username or password.");
        }
        User user = found.get();
        audit.record(user.id(), AuditEvent.LOGIN_PASSWORD_OK, ip, null);
        return loginChallenges.start(user);
    }

    /** Emails a code for an open login challenge. At most 3 codes per challenge. */
    public void sendEmailCode(EmailCodeRequest request, String ip) {
        rateLimiter.check("otp-send-ip", ip, properties.rateLimits().otpSendPerIp());
        Instant now = clock.instant();
        UUID challengeId = request.challengeId();
        var challenge = challenges.findActive(challengeId, Purpose.LOGIN, now)
                .orElseThrow(LoginChallenges::invalidChallenge);
        User user = users.findById(challenge.userId()).orElseThrow(LoginChallenges::invalidChallenge);

        String code = otpCodes.newCode();
        if (!challenges.storeOtp(challengeId, Purpose.LOGIN, otpCodes.hash(challengeId, code),
                MAX_EMAIL_CODES_PER_CHALLENGE, now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_codes",
                    "Too many codes were sent for this sign-in. Please start again.");
        }
        mailer.send(user.email(), "Your Finance Tracker sign-in code",
                "Your sign-in code is " + code + ".\n\nIt expires in "
                        + properties.loginChallengeTtl().toMinutes() + " minutes. "
                        + "If you did not try to sign in, change your password.");
    }

    public Session verify(VerifyRequest request, String ip) {
        Instant now = clock.instant();
        // Use up one attempt first; an unknown, expired, used or exhausted challenge stops here.
        Attempt attempt = challenges.reserveAttempt(request.challengeId(), Purpose.LOGIN, now)
                .orElseThrow(LoginChallenges::invalidChallenge);
        User user = users.findById(attempt.userId()).filter(User::isActive)
                .orElseThrow(LoginChallenges::invalidChallenge);

        boolean valid;
        boolean enablesTotp = false;
        switch (request.method()) {
            case TOTP -> {
                valid = verifyTotp(user, request.code(), now);
                enablesTotp = valid && !user.totpEnabled();
            }
            case EMAIL -> valid = otpCodes.matches(request.challengeId(), request.code(), attempt.otpHash());
            default -> valid = false;
        }
        if (!valid) {
            audit.record(user.id(), AuditEvent.MFA_FAILED, ip, request.method().name());
            throw ApiException.unauthorized("invalid_code", "The code is not correct.");
        }
        return loginChallenges.complete(user, request.challengeId(), enablesTotp, ip);
    }

    /** Valid only for a time step newer than the last one used (blocks replay of a seen code). */
    private boolean verifyTotp(User user, String code, Instant now) {
        if (user.totpSecretEnc() == null) {
            return false;
        }
        OptionalLong step = totp.matchingStep(cipher.decrypt(user.totpSecretEnc()), code, now);
        return step.isPresent() && users.advanceTotpStep(user.id(), step.getAsLong());
    }
}
