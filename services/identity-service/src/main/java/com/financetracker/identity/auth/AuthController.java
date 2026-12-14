package com.financetracker.identity.auth;

import com.financetracker.identity.auth.AuthDtos.ChallengeResponse;
import com.financetracker.identity.auth.AuthDtos.EmailCodeRequest;
import com.financetracker.identity.auth.AuthDtos.LoginRequest;
import com.financetracker.identity.auth.AuthDtos.MessageResponse;
import com.financetracker.identity.auth.AuthDtos.SessionResponse;
import com.financetracker.identity.auth.AuthDtos.VerifyRequest;
import com.financetracker.identity.config.IdentityProperties;
import com.financetracker.identity.ratelimit.RateLimiter;
import com.financetracker.identity.token.RefreshCookie;
import com.financetracker.identity.token.SessionService;
import com.financetracker.identity.token.SessionService.Session;
import com.financetracker.identity.user.RegisterRequest;
import com.financetracker.identity.user.RegistrationService;
import com.financetracker.identity.user.UserResponse;
import com.financetracker.identity.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Registration, login with 2FA, token refresh and logout. All endpoints are public. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final RegistrationService registration;
    private final LoginService login;
    private final SessionService sessions;
    private final RefreshCookie refreshCookie;
    private final RateLimiter rateLimiter;
    private final IdentityProperties properties;

    public AuthController(RegistrationService registration, LoginService login, SessionService sessions,
                          RefreshCookie refreshCookie, RateLimiter rateLimiter, IdentityProperties properties) {
        this.registration = registration;
        this.login = login;
        this.sessions = sessions;
        this.refreshCookie = refreshCookie;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        String ip = http.getRemoteAddr();
        rateLimiter.check("register-ip", ip, properties.rateLimits().registerPerIp());
        return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(registration.register(request, ip)));
    }

    @PostMapping("/login")
    public ChallengeResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return login.passwordStep(request, http.getRemoteAddr());
    }

    @PostMapping("/login/email-code")
    public ResponseEntity<MessageResponse> emailCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest http) {
        login.sendEmailCode(request, http.getRemoteAddr());
        return ResponseEntity.accepted().body(new MessageResponse("We sent a sign-in code to your email."));
    }

    @PostMapping("/login/verify")
    public ResponseEntity<SessionResponse> verify(@Valid @RequestBody VerifyRequest request, HttpServletRequest http) {
        return sessionResponse(login.verify(request, http.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<SessionResponse> refresh(
            @CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken,
            HttpServletRequest http, HttpServletResponse response) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw ApiException.unauthorized("invalid_session", "Your session has ended. Please log in again.");
        }
        try {
            return sessionResponse(sessions.refresh(refreshToken, http.getRemoteAddr()));
        } catch (ApiException e) {
            // Clear the dead cookie so the browser stops sending it; the error body is added later.
            response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.clear());
            throw e;
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RefreshCookie.NAME, required = false) String refreshToken, HttpServletRequest http) {
        sessions.logout(refreshToken, http.getRemoteAddr());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie.clear()).build();
    }

    ResponseEntity<SessionResponse> sessionResponse(Session session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie.create(session.refreshToken()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new SessionResponse(session.accessToken().value(), "Bearer",
                        session.accessToken().expiresInSeconds(), UserResponse.from(session.user())));
    }
}
