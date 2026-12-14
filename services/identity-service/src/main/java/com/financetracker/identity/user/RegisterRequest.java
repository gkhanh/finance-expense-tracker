package com.financetracker.identity.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Registration input. There is deliberately no {@code role} field: the role is always set by the
 * server (fixes old bug #2, where a client could register itself as ADMIN). Unknown JSON fields
 * such as {@code "role": "ADMIN"} are ignored.
 */
public record RegisterRequest(
        @NotBlank
        @Size(min = 3, max = 32)
        @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "Use letters, digits, dot, dash or underscore")
        String username,

        @NotBlank @Email @Size(max = 254)
        String email,

        @NotBlank
        @Size(min = 10, max = 72, message = "Password must be 10 to 72 characters long")
        @Pattern(regexp = "^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z])(?=.*[^A-Za-z0-9]).*$",
                message = "Password needs a digit, a lowercase letter, an uppercase letter and a symbol")
        String password) {

    // 72 is bcrypt's input limit: longer passwords would be silently truncated.
}
