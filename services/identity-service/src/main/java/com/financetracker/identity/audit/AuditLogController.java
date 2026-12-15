package com.financetracker.identity.audit;

import com.financetracker.identity.audit.AuditLog.Entry;
import com.financetracker.identity.web.ApiException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Security events for administrators. The ADMIN role is checked in {@code SecurityConfig}. */
@RestController
public class AuditLogController {

    private static final int MAX_LIMIT = 100;

    private final AuditLog audit;

    public AuditLogController(AuditLog audit) {
        this.audit = audit;
    }

    /** Newest first; for the next page, pass the id of the last entry as {@code before}. */
    @GetMapping("/api/admin/audit-log")
    List<Entry> entries(@RequestParam(required = false) String username, @RequestParam(required = false) Long before,
                        @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw ApiException.badRequest("invalid_limit", "The limit must be between 1 and " + MAX_LIMIT + ".");
        }
        return audit.entries(username == null || username.isBlank() ? null : username.trim(), before, limit);
    }
}
