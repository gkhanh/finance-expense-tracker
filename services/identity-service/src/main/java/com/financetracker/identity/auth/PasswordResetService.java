package com.financetracker.identity.auth;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.auth.AuthDtos.ForgotPasswordResponse;
import com.financetracker.identity.auth.AuthDtos.ResetPasswordRequest;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.mail.Mailer;
import com.financetracker.identity.mfa.ChallengeRepository;
import com.financetracker.identity.mfa.ChallengeRepository.Attempt;
import com.financetracker.identity.mfa.ChallengeRepository.Purpose;
import com.financetracker.identity.mfa.OtpCodes;
import com.financetracker.identity.ratelimit.RateLimiter;
import com.financetracker.identity.token.SessionService;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Forgot password" with an emailed code.
 *
 * <p>Fixes old bug #4, where the code was looked up by its value alone (any user's code worked),
 * came from {@code java.util.Random}, had no attempt limit, and the response said whether the
 * email was registered. Now:
 * <ul>
 *   <li>The code belongs to a challenge (one user) and is HMAC-hashed with a server pepper.</li>
 *   <li>Each challenge allows 5 attempts; requests are rate limited per IP and per email.</li>
 *   <li>Unknown emails get the same answer with a random challenge id that is never stored, and
 *       a reset against it fails exactly like a wrong code. Nothing reveals who is registered.</li>
 *   <li>A successful reset ends every session of the user: if the password leaked, so may have
 *       the sessions.</li>
 * </ul>
 */
@Service
public class PasswordResetService {

    static final String GENERIC_FORGOT_MESSAGE =
            "If an account exists for this email, we sent a code to reset the password.";

    private final UserRepository users;
    private final ChallengeRepository challenges;
    private final OtpCodes otpCodes;
    private final Mailer mailer;
    private final SessionService sessions;
    private final RateLimiter rateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PasswordResetService(UserRepository users, ChallengeRepository challenges, OtpCodes otpCodes,
                                Mailer mailer, SessionService sessions, RateLimiter rateLimiter,
                                PasswordEncoder passwordEncoder, AuditLog audit, IdentityProperties properties,
                                TransactionTemplate transactions, Clock clock) {
        this.users = users;
        this.challenges = challenges;
        this.otpCodes = otpCodes;
        this.mailer = mailer;
        this.sessions = sessions;
        this.rateLimiter = rateLimiter;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.properties = properties;
        this.transactions = transactions;
        this.clock = clock;
    }

    public ForgotPasswordResponse forgot(String email, String ip) {
        rateLimiter.check("pw-forgot-ip", ip, properties.rateLimits().passwordForgotPerIp());
        // Keyed by the submitted email, so unknown and known emails are limited alike.
        rateLimiter.check("pw-forgot-account", email.trim(), properties.rateLimits().passwordForgotPerAccount());

        UUID challengeId = UUID.randomUUID();
        Optional<User> user = users.findByEmail(email.trim()).filter(User::isActive);
        if (user.isPresent()) {
            Instant now = clock.instant();
            String code = otpCodes.newCode();
            challenges.insert(challengeId, user.get().id(), Purpose.PASSWORD_RESET, now,
                    now.plus(properties.resetChallengeTtl()), otpCodes.hash(challengeId, code));
            audit.record(user.get().id(), AuditEvent.PASSWORD_RESET_REQUESTED, ip, null);
            mailer.send(user.get().email(), "Reset your Finance Tracker password",
                    "Your password reset code is " + code + ".\n\nIt expires in "
                            + properties.resetChallengeTtl().toMinutes() + " minutes. "
                            + "If you did not ask to reset your password, you can ignore this email.");
        } else {
            // Same work as the real path, so timing does not reveal the answer either.
            otpCodes.hash(challengeId, otpCodes.newCode());
        }
        return new ForgotPasswordResponse(challengeId, GENERIC_FORGOT_MESSAGE);
    }

    public void reset(ResetPasswordRequest request, String ip) {
        Instant now = clock.instant();
        // Counts the attempt first (committed even if the code is wrong).
        Attempt attempt = challenges.reserveAttempt(request.challengeId(), Purpose.PASSWORD_RESET, now)
                .orElseThrow(PasswordResetService::invalidCode);
        if (!otpCodes.matches(request.challengeId(), request.code(), attempt.otpHash())) {
            audit.record(attempt.userId(), AuditEvent.PASSWORD_RESET_FAILED, ip, null);
            throw invalidCode();
        }
        // bcrypt is slow on purpose; do it before opening the transaction, not while holding locks.
        String newHash = passwordEncoder.encode(request.newPassword());

        User user = transactions.execute(status -> {
            if (!challenges.consume(request.challengeId(), now)) {
                throw invalidCode();
            }
            User current = users.findById(attempt.userId()).filter(User::isActive)
                    .orElseThrow(PasswordResetService::invalidCode);
            users.updatePassword(current.id(), newHash, now);
            sessions.revokeAll(current.id());
            audit.record(current.id(), AuditEvent.PASSWORD_RESET, ip, null);
            return current;
        });
        mailer.send(user.email(), "Your Finance Tracker password was changed",
                "Your password was just changed and every device was signed out.\n\n"
                        + "If this was not you, contact support immediately.");
    }

    /**
     * One answer for every failure (wrong code, expired, used up, or a challenge id that never
     * existed), so the reset step cannot be used to find out which emails are registered.
     */
    private static ApiException invalidCode() {
        return ApiException.badRequest("invalid_reset_code",
                "The code is not correct or has expired. Please request a new one.");
    }
}
