package com.financetracker.identity.avatar;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Avatar upload and removal. Files get a fresh random key on every upload, which means the URL
 * reveals nothing about the user, cannot be guessed, and can be cached forever (a new picture
 * gets a new URL).
 */
@Service
public class AvatarService {

    /** 32 hex characters + an extension we produced ourselves. Anything else is not an avatar. */
    static final Pattern KEY = Pattern.compile("[a-f0-9]{32}\\.(png|jpg|webp)");

    private static final Logger log = LoggerFactory.getLogger(AvatarService.class);

    private final AvatarStore store;
    private final UserRepository users;
    private final AuditLog audit;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public AvatarService(AvatarStore store, UserRepository users, AuditLog audit,
                         TransactionTemplate transactions, Clock clock) {
        this.store = store;
        this.users = users;
        this.audit = audit;
        this.transactions = transactions;
        this.clock = clock;
    }

    public User upload(UUID userId, byte[] content, String ip) {
        ImageType type = ImageType.detect(content).orElseThrow(() -> new ApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_image", "Upload a PNG, JPEG or WebP image."));
        byte[] id = new byte[16];
        random.nextBytes(id);
        String key = HexFormat.of().formatHex(id) + "." + type.extension();

        // The file first: if the database update fails we only leave an unreferenced file behind,
        // never a user pointing at a missing file.
        store.save(key, content);
        return replaceKey(userId, key, ip);
    }

    public User remove(UUID userId, String ip) {
        return replaceKey(userId, null, ip);
    }

    public Optional<StoredAvatar> load(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        ImageType type = ImageType.fromExtension(key.substring(key.indexOf('.') + 1)).orElseThrow();
        return store.load(key).map(bytes -> new StoredAvatar(bytes, type));
    }

    public record StoredAvatar(byte[] content, ImageType type) {}

    private User replaceKey(UUID userId, String newKey, String ip) {
        String[] oldKey = new String[1];
        User updated = transactions.execute(status -> {
            User user = users.findById(userId)
                    .orElseThrow(() -> ApiException.notFound("user_not_found", "User not found."));
            oldKey[0] = user.avatarKey();
            users.setAvatarKey(userId, newKey, clock.instant());
            audit.record(userId, AuditEvent.AVATAR_CHANGED, ip, newKey == null ? "removed" : "uploaded");
            return users.findById(userId).orElseThrow();
        });
        if (oldKey[0] != null) {
            try {
                store.delete(oldKey[0]);
            } catch (RuntimeException e) {
                log.warn("Could not delete old avatar {}: {}", oldKey[0], e.toString());
            }
        }
        return updated;
    }
}
