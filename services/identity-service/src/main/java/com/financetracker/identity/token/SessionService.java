package com.financetracker.identity.token;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.token.AccessTokenIssuer.AccessToken;
import com.financetracker.identity.token.RefreshTokenRepository.StoredToken;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sessions = one access token (short, stateless) + one refresh token (long, revocable).
 *
 * <h2>Refresh-token rotation with reuse detection</h2>
 * Every refresh exchanges the current refresh token for a new one; the old one is marked
 * "rotated". All tokens descended from one login form a <em>family</em>. If a rotated token is
 * ever presented again, two parties hold copies of it: the real user and a thief. We cannot tell
 * which is which, so the whole family is revoked and both must log in again (with 2FA).
 * The thief's window is therefore at most one access-token lifetime.
 */
@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final AccessTokenIssuer accessTokens;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public SessionService(RefreshTokenRepository tokens, UserRepository users, AccessTokenIssuer accessTokens,
                          AuditLog audit, IdentityProperties properties, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.accessTokens = accessTokens;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    public record Session(AccessToken accessToken, String refreshToken, User user) {}

    /** Starts a new session (a new token family) after a completed login. */
    @Transactional
    public Session start(User user, Instant mfaAuthenticatedAt) {
        String refreshToken = newRefreshToken(user.id(), UUID.randomUUID(), mfaAuthenticatedAt);
        return new Session(accessTokens.issue(user, mfaAuthenticatedAt), refreshToken, user);
    }

    /**
     * Exchanges a refresh token for a new session. {@code noRollbackFor} keeps the family
     * revocation committed even though the request then fails with 401.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawToken, String ip) {
        Instant now = clock.instant();
        StoredToken stored = tokens.findByHashForUpdate(hash(rawToken)).orElseThrow(SessionService::invalidSession);

        if (stored.rotatedAt() != null || stored.revokedAt() != null) {
            int revoked = tokens.revokeFamily(stored.familyId(), now);
            if (stored.rotatedAt() != null) {
                log.warn("Refresh token reuse detected for user {}; revoked {} token(s)", stored.userId(), revoked);
                audit.record(stored.userId(), AuditEvent.TOKEN_REUSE_DETECTED, ip, "family=" + stored.familyId());
            }
            throw invalidSession();
        }
        if (!stored.expiresAt().isAfter(now)) {
            throw invalidSession();
        }
        User user = users.findById(stored.userId()).filter(User::isActive).orElseThrow(SessionService::invalidSession);

        tokens.markRotated(stored.id(), now);
        String next = newRefreshToken(user.id(), stored.familyId(), stored.mfaAuthenticatedAt());
        return new Session(accessTokens.issue(user, stored.mfaAuthenticatedAt()), next, user);
    }

    /** Logs out the session the token belongs to (its whole family). Unknown tokens are ignored. */
    @Transactional
    public void logout(String rawToken, String ip) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        tokens.findByHashForUpdate(hash(rawToken)).ifPresent(stored -> {
            tokens.revokeFamily(stored.familyId(), clock.instant());
            audit.record(stored.userId(), AuditEvent.LOGOUT, ip, null);
        });
    }

    /** Ends every session of a user, e.g. after a password reset. */
    @Transactional
    public void revokeAll(UUID userId) {
        tokens.revokeAllForUser(userId, clock.instant());
    }

    private String newRefreshToken(UUID userId, UUID familyId, Instant mfaAt) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        tokens.insert(UUID.randomUUID(), userId, familyId, hash(raw), mfaAt, now.plus(properties.refreshTokenTtl()), now);
        return raw;
    }

    /** SHA-256 is enough here (no pepper needed): the token has 256 random bits, so it cannot be guessed. */
    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException invalidSession() {
        return ApiException.unauthorized("invalid_session", "Your session has ended. Please log in again.");
    }
}
