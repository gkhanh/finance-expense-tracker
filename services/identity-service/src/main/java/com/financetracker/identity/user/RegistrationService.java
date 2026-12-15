package com.financetracker.identity.user;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.outbox.IdentityEvents;
import com.financetracker.identity.outbox.IdentityEvents.UserRegistered;
import com.financetracker.identity.outbox.OutboxWriter;
import com.financetracker.identity.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates users. The user row, the {@code UserRegistered} outbox event and the audit entry commit
 * in one transaction: either the user exists and the world will hear about it, or neither.
 */
@Service
public class RegistrationService {

    private final UserRepository users;
    private final OutboxWriter outbox;
    private final AuditLog audit;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public RegistrationService(UserRepository users, OutboxWriter outbox, AuditLog audit,
                               PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.outbox = outbox;
        this.audit = audit;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    /** Registers a customer with a password. */
    @Transactional
    public User register(RegisterRequest request, String ip) {
        return create(request.username().trim(), request.email().trim(), passwordEncoder.encode(request.password()), ip);
    }

    /**
     * Creates a user without a password (first Google login). Must run inside the caller's
     * transaction so the account and its link to Google commit together.
     */
    @Transactional
    public User createWithoutPassword(String username, String email, String ip) {
        return create(username, email, null, ip);
    }

    private User create(String username, String email, String passwordHash, String ip) {
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        try {
            users.insert(id, username, email, passwordHash, now);
        } catch (DuplicateKeyException e) {
            // The unique indexes are the source of truth: no check-then-insert race is possible.
            throw alreadyRegistered();
        }
        // After the insert on purpose: an account with this name that is being closed right now
        // holds the index entry, so the insert has waited for it and this sees its result.
        if (users.isRetired(username)) {
            throw alreadyRegistered();
        }
        outbox.write(IdentityEvents.TOPIC, id.toString(), UserRegistered.TYPE,
                new UserRegistered(id, username, email, now));
        audit.record(id, AuditEvent.REGISTERED, ip, null);
        return users.findById(id).orElseThrow();
    }

    private static ApiException alreadyRegistered() {
        return ApiException.conflict("already_registered", "This username or email is already registered.");
    }
}
