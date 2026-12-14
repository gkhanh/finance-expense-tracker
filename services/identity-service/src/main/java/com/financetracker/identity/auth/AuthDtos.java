package com.financetracker.identity.auth;

import com.financetracker.identity.user.UserResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Request and response bodies of the /api/auth endpoints. */
public final class AuthDtos {

    private AuthDtos() {}

    /** {@code login} is a username or an email. */
    public record LoginRequest(@NotBlank @Size(max = 254) String login, @NotBlank @Size(max = 72) String password) {}

    public enum ChallengeStatus { MFA_REQUIRED, MFA_SETUP_REQUIRED }

    public enum Method { TOTP, EMAIL }

    /**
     * Result of the first login step. The client must complete the challenge with a second factor.
     * {@code otpauthUrl} and {@code totpSecret} are only present during TOTP enrolment
     * ({@code MFA_SETUP_REQUIRED}), and only after the password (or Google) check succeeded.
     */
    public record ChallengeResponse(ChallengeStatus status, UUID challengeId, List<Method> methods,
                                    String otpauthUrl, String totpSecret) {}

    public record EmailCodeRequest(@NotNull UUID challengeId) {}

    public record VerifyRequest(@NotNull UUID challengeId, @NotNull Method method,
                                @NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code") String code) {}

    public record SessionResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {}

    public record GoogleLoginRequest(@NotBlank @Size(max = 4096) String idToken) {}

    public record ForgotPasswordRequest(@NotBlank @Size(max = 254) String email) {}

    public record ForgotPasswordResponse(UUID challengeId, String message) {}

    public record ResetPasswordRequest(
            @NotNull UUID challengeId,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code") String code,
            @NotBlank
            @Size(min = 10, max = 72, message = "Password must be 10 to 72 characters long")
            @Pattern(regexp = "^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z])(?=.*[^A-Za-z0-9]).*$",
                    message = "Password needs a digit, a lowercase letter, an uppercase letter and a symbol")
            String newPassword) {}

    public record MessageResponse(String message) {}
}
