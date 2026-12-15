package com.financetracker.identity.closure;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.auth.google.OAuthIdentityRepository;
import com.financetracker.identity.outbox.IdentityEvents;
import com.financetracker.identity.outbox.IdentityEvents.UserClosed;
import com.financetracker.identity.outbox.OutboxWriter;
import com.financetracker.identity.token.SessionService;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step 2 of closing an account: banking-core has closed the wallet, now the person is forgotten
 * here and {@code UserClosed} tells the other services to do the same.
 *
 * <p>An access token issued before keeps working until it expires (15 minutes at most), but the
 * closed wallet refuses everything it could be used for.
 */
@Service
public class AccountClosure {

    private static final Logger log = LoggerFactory.getLogger(AccountClosure.class);

    private final UserRepository users;
    private final OAuthIdentityRepository identities;
    private final SessionService sessions;
    private final OutboxWriter outbox;
    private final AuditLog audit;
    private final Clock clock;

    public AccountClosure(UserRepository users, OAuthIdentityRepository identities, SessionService sessions,
                          OutboxWriter outbox, AuditLog audit, Clock clock) {
        this.users = users;
        this.identities = identities;
        this.sessions = sessions;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /** @return the key of the avatar file to delete once this has committed, if there is one */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> close(UUID userId) {
        Optional<User> found = users.findById(userId);
        if (found.isEmpty() || found.get().status() == User.Status.CLOSED) {
            log.warn("AccountClosed for user {}, who is unknown or already closed", userId);
            return Optional.empty();
        }
        User user = found.get();
        Instant now = clock.instant();
        // 24 hex characters of the id: unique, meaningless, and within the 32 a username may have.
        String replacement = "closed_" + userId.toString().replace("-", "").substring(0, 24);
        users.close(user, replacement, now);
        identities.unlinkAll(userId);
        sessions.revokeAll(userId);
        audit.record(userId, AuditEvent.ACCOUNT_CLOSED, null, null);
        outbox.write(IdentityEvents.TOPIC, userId.toString(), UserClosed.TYPE, new UserClosed(userId, replacement, now));
        return Optional.ofNullable(user.avatarKey());
    }
}
