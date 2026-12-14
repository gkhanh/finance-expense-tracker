package com.financetracker.identity.auth;

import com.financetracker.identity.auth.AuthDtos.ForgotPasswordRequest;
import com.financetracker.identity.auth.AuthDtos.ForgotPasswordResponse;
import com.financetracker.identity.auth.AuthDtos.MessageResponse;
import com.financetracker.identity.auth.AuthDtos.ResetPasswordRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/password")
public class PasswordResetController {

    private final PasswordResetService passwordReset;

    public PasswordResetController(PasswordResetService passwordReset) {
        this.passwordReset = passwordReset;
    }

    /** Always 202 with a challenge id, whether or not the email is registered. */
    @PostMapping("/forgot")
    public ResponseEntity<ForgotPasswordResponse> forgot(@Valid @RequestBody ForgotPasswordRequest request,
                                                         HttpServletRequest http) {
        return ResponseEntity.accepted().body(passwordReset.forgot(request.email(), http.getRemoteAddr()));
    }

    @PostMapping("/reset")
    public MessageResponse reset(@Valid @RequestBody ResetPasswordRequest request, HttpServletRequest http) {
        passwordReset.reset(request, http.getRemoteAddr());
        return new MessageResponse("Your password was changed. Please sign in again.");
    }
}
