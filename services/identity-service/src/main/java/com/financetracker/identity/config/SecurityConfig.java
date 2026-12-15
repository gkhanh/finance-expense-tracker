package com.financetracker.identity.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * HTTP security for identity-service.
 *
 * <ul>
 *   <li>Stateless: no server session; every request carries a bearer access token.</li>
 *   <li>CSRF protection is off because browsers never attach bearer tokens automatically. The one
 *       cookie (the refresh token) is SameSite=Strict and only valid on /api/auth.</li>
 *   <li>No CORS configuration: the web app reaches the API through the same origin (Nginx in
 *       production, the Angular dev-server proxy locally). Fixes old bug #8 (two conflicting
 *       CORS configs, one allowing every origin).</li>
 *   <li>The token's {@code roles} claim becomes Spring authorities ({@code ROLE_CUSTOMER} ...),
 *       and the principal name is the token's {@code sub} (the user's UUID).</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter authentication = new JwtAuthenticationConverter();
        authentication.setJwtGrantedAuthoritiesConverter(roles);

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**", "/.well-known/jwks.json", "/api/avatars/**",
                                "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt
                        .decoder(jwtDecoder)
                        .jwtAuthenticationConverter(authentication)));
        return http.build();
    }
}
