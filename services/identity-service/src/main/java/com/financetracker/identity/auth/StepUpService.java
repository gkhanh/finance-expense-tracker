package com.financetracker.identity.auth;

import com.financetracker.identity.audit.AuditLog;
import com.financetracker.identity.audit.AuditLog.AuditEvent;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.mfa.SecretCipher;
import com.financetracker.identity.mfa.TotpService;
import com.financetracker.identity.ratelimit.RateLimiter;
import com.financetracker.identity.token.AccessTokenIssuer;
import com.financetracker.identity.token.AccessTokenIssuer.AccessToken;
import com.financetracker.identity.user.User;
import com.financetracker.identity.user.UserRepository;
import com.financetracker.identity.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Step-up authentication: a signed-in user proves the second factor again, right now, before a
 * risky action (a large withdrawal). The answer is a new access token whose {@code mfa_at}
 * claim is the current time; banking-core accepts the action only if that claim is recent.
 *
 * <p>Same TOTP rules as login: a code from an already used 30-second step is refused (replay
 * protection), and attempts are rate-limited per user, because six digits are guessable
 * without a limit. Only TOTP is offered: an emailed code would make a stolen mailbox enough.
 */
@Service
public class StepUpService {

    private final UserRepository users;
    private final TotpService totp;
    private final SecretCipher cipher;
    private final RateLimiter rateLimiter;
    private final AccessTokenIssuer tokens;
    private final AuditLog audit;
    private final IdentityProperties properties;
    private final Clock clock;

    public StepUpService(UserRepository users, TotpService totp, SecretCipher cipher, RateLimiter rateLimiter,
                         AccessTokenIssuer tokens, AuditLog audit, IdentityProperties properties, Clock clock) {
        this.users = users;
        this.totp = totp;
        this.cipher = cipher;
        this.rateLimiter = rateLimiter;
        this.tokens = tokens;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    public AccessToken stepUp(UUID userId, String code, String ip) {
        rateLimiter.check("step-up-account", userId.toString(), properties.rateLimits().stepUpPerAccount());
        User user = users.findById(userId).filter(User::isActive)
                .orElseThrow(() -> ApiException.unauthorized("invalid_token", "Please sign in again."));
        Instant now = clock.instant();
        if (user.totpSecretEnc() == null || !user.totpEnabled()) {
            throw ApiException.forbidden("totp_not_enabled", "Set up an authenticator app first.");
        }
        OptionalLong step = totp.matchingStep(cipher.decrypt(user.totpSecretEnc()), code, now);
        if (step.isEmpty() || !users.advanceTotpStep(user.id(), step.getAsLong())) {
            audit.record(user.id(), AuditEvent.STEP_UP_FAILED, ip, null);
            throw ApiException.unauthorized("invalid_code", "The code is not correct.");
        }
        audit.record(user.id(), AuditEvent.STEP_UP_OK, ip, null);
        return tokens.issue(user, now);
    }

    @RestController
    static class StepUpController {

        private final StepUpService stepUp;

        StepUpController(StepUpService stepUp) {
            this.stepUp = stepUp;
        }

        record StepUpRequest(@NotBlank @Pattern(regexp = "\\d{6}") String code) {}

        record StepUpResponse(String accessToken, long expiresIn) {}

        /** Under /api/users, so it needs a valid access token (/api/auth/** is open). */
        @PostMapping("/api/users/me/step-up")
        StepUpResponse stepUp(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StepUpRequest request,
                              HttpServletRequest http) {
            AccessToken token = stepUp.stepUp(UUID.fromString(jwt.getSubject()), request.code(), http.getRemoteAddr());
            return new StepUpResponse(token.value(), token.expiresInSeconds());
        }
    }
}
