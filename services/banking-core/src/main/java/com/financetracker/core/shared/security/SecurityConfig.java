package com.financetracker.core.shared.security;

import com.financetracker.core.shared.config.CoreProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * banking-core is an OAuth2 resource server: it accepts identity-service's RS256 access tokens
 * and verifies them <b>locally</b> with the public keys from identity's JWKS endpoint (ADR-005).
 * identity-service is not called per request; the key set is downloaded once, cached, and
 * fetched again only when a token names an unknown key id ({@code kid}), which is how key
 * rotation works without downtime.
 *
 * <p>Stateless, no CSRF (bearer tokens are never sent automatically by browsers), no CORS (the
 * browser reaches the API through the same origin via Nginx). {@code /api/admin} is for staff,
 * every other {@code /api} endpoint for customers; a customer is always the token's {@code sub},
 * never an id from the request.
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
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                        // Called by the bank, not by users: authenticated by its HMAC signature
                        // (bank module), not by a JWT. Nginx does not route it from the internet.
                        .requestMatchers(HttpMethod.POST, "/webhooks/bank").permitAll()
                        // Staff (docs/design/M4.md): FINANCE works with money differences, only
                        // ADMIN touches customers and reads who did what. First match wins.
                        .requestMatchers(HttpMethod.PUT, "/api/admin/customers/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/actions").hasRole("ADMIN")
                        .requestMatchers("/api/admin/**").hasAnyRole("FINANCE", "ADMIN")
                        .requestMatchers("/api/**").hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt
                        .decoder(jwtDecoder)
                        .jwtAuthenticationConverter(authentication)));
        return http.build();
    }

    /** Signature from identity's JWKS, then expiry (30 s skew, our clock), issuer and audience. */
    @Bean
    JwtDecoder jwtDecoder(CoreProperties properties, Clock clock) {
        CoreProperties.Security config = properties.security();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(config.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ofSeconds(30));
        timestamps.setClock(clock);
        JwtClaimValidator<List<String>> audience = new JwtClaimValidator<>(
                JwtClaimNames.AUD, aud -> aud != null && aud.contains(config.audience()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps, new JwtIssuerValidator(config.issuer()), audience));
        return decoder;
    }
}
