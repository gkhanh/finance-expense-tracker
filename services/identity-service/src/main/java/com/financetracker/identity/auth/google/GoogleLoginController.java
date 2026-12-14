package com.financetracker.identity.auth.google;

import com.financetracker.identity.auth.AuthDtos.ChallengeResponse;
import com.financetracker.identity.auth.AuthDtos.GoogleLoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GoogleLoginController {

    private final GoogleLoginService googleLogin;

    public GoogleLoginController(GoogleLoginService googleLogin) {
        this.googleLogin = googleLogin;
    }

    /** Google ID token in, 2FA challenge out (the same response as the password step). */
    @PostMapping("/api/auth/google")
    public ChallengeResponse login(@Valid @RequestBody GoogleLoginRequest request, HttpServletRequest http) {
        return googleLogin.login(request.idToken(), http.getRemoteAddr());
    }
}
