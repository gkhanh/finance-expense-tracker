package com.financetracker.identity.auth.google;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.auth.AuthDtos.ChallengeResponse;
import com.financetracker.identity.auth.LoginChallenges;
import com.financetracker.identity.auth.google.GoogleIdTokenDecoder.GoogleIdentity;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.ratelimit.RateLimiter;
import com.financetracker.identity.user.RegistrationService;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Sign in with Google" as a first factor. A verified Google token replaces the password step;
 * the user then completes the same 2FA challenge as a password login (old bug #3: the old Google
 * path let a username plus a 6-digit code through without any Google proof).
 *
 * <p><b>No automatic linking to an existing password account.</b> We do not verify emails at
 * registration, so someone could register {@code victim@gmail.com} with their own password and
 * TOTP before the victim ever signs in with Google ("pre-account hijacking"). Linking that account
 * on the victim's Google login would hand the attacker a working password. Instead the user is
 * asked to sign in with the password (account linking from settings is a later feature).
 */
@Service
public class GoogleLoginService {

    private final GoogleIdTokenDecoder decoder;
    private final OAuthIdentityRepository identities;
    private final UserRepository users;
    private final RegistrationService registration;
    private final LoginChallenges loginChallenges;
    private final RateLimiter rateLimiter;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public GoogleLoginService(GoogleIdTokenDecoder decoder, OAuthIdentityRepository identities, UserRepository users,
                              RegistrationService registration, LoginChallenges loginChallenges,
                              RateLimiter rateLimiter, AuditLog audit, IdentityProperties properties,
                              TransactionTemplate transactions, Clock clock) {
        this.decoder = decoder;
        this.identities = identities;
        this.users = users;
        this.registration = registration;
        this.loginChallenges = loginChallenges;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.properties = properties;
        this.transactions = transactions;
        this.clock = clock;
    }

    public ChallengeResponse login(String idToken, String ip) {
        if (!properties.google().enabled()) {
            throw ApiException.notFound("google_login_disabled", "Google sign-in is not available.");
        }
        rateLimiter.check("login-ip", ip, properties.rateLimits().loginPerIp());

        GoogleIdentity google = decoder.decode(idToken);
        if (!google.emailVerified()) {
            throw ApiException.unauthorized("google_email_unverified",
                    "Your Google email address is not verified. Verify it with Google first.");
        }
        User user = transactions.execute(status -> findOrCreate(google, ip));
        if (!user.isActive()) {
            throw ApiException.unauthorized("invalid_credentials", "This account cannot sign in.");
        }
        audit.record(user.id(), AuditEvent.GOOGLE_LOGIN_OK, ip, null);
        return loginChallenges.start(user);
    }

    private User findOrCreate(GoogleIdentity google, String ip) {
        Optional<UUID> linked = identities.findUserId(OAuthIdentityRepository.GOOGLE, google.subject());
        if (linked.isPresent()) {
            return users.findById(linked.get()).orElseThrow();
        }
        if (users.findByEmail(google.email()).isPresent()) {
            throw ApiException.conflict("account_exists",
                    "An account with this email already exists. Sign in with your password.");
        }
        User created = registration.createWithoutPassword(freeUsername(google.email()), google.email(), ip);
        identities.link(OAuthIdentityRepository.GOOGLE, google.subject(), created.id(), clock.instant());
        audit.record(created.id(), AuditEvent.GOOGLE_ACCOUNT_LINKED, ip, null);
        return created;
    }

    /** A username from the email's local part, made valid and unique (users can change it later). */
    String freeUsername(String email) {
        String local = email.substring(0, Math.max(0, email.indexOf('@'))).toLowerCase(Locale.ROOT);
        String base = local.replaceAll("[^a-z0-9._-]", "_");
        if (base.length() < 3) {
            base = "user_" + base;
        }
        base = base.substring(0, Math.min(base.length(), 24));
        for (int i = 0; i < 5; i++) {
            String candidate = i == 0 ? base : base + "_" + (1000 + random.nextInt(9000));
            if (!users.usernameExists(candidate)) {
                return candidate;
            }
        }
        return base + "_" + UUID.randomUUID().toString().substring(0, 6);
    }
}
