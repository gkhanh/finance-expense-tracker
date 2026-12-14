package com.financetracker.identity.token;

import com.financetracker.identity.config.IdentityProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * The RSA key pair that signs access tokens.
 *
 * <p><b>Why RS256 (asymmetric) instead of the old HS256 (shared secret)?</b> With HS256 every
 * service that verifies tokens needs the secret, and so could also <em>mint</em> tokens. With
 * RS256 only identity-service holds the private key; other services fetch the public key from
 * {@code /.well-known/jwks.json} and can verify but never forge. The key id ({@code kid}) in each
 * token says which key signed it, which allows key rotation: publish the new key, start signing
 * with it, and drop the old one after the last token signed with it has expired (15 min).
 */
@Configuration
public class JwtKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtKeyConfig.class);

    @Bean
    RSAKey signingKey(IdentityProperties properties) throws GeneralSecurityException, IOException, JOSEException {
        KeyPair pair = loadKeyPair(properties.jwt());
        return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey(pair.getPrivate())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .keyIDFromThumbprint()
                .build();
    }

    @Bean
    JwtEncoder jwtEncoder(RSAKey signingKey) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)));
    }

    /**
     * Verifies our own tokens for identity's protected endpoints: signature, expiry, issuer and
     * audience. Other services build the same decoder from the JWKS URL instead of the key.
     */
    @Bean
    JwtDecoder jwtDecoder(RSAKey signingKey, IdentityProperties properties, Clock clock) throws JOSEException {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey()).build();
        // exp/nbf are checked against the same Clock that issued the token (30 s skew allowed).
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ofSeconds(30));
        timestamps.setClock(clock);
        JwtClaimValidator<List<String>> audience = new JwtClaimValidator<>(
                JwtClaimNames.AUD, aud -> aud != null && aud.contains(properties.audience()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps, new JwtIssuerValidator(properties.issuer()), audience));
        return decoder;
    }

    private static KeyPair loadKeyPair(IdentityProperties.Jwt config) throws GeneralSecurityException, IOException {
        String pem = config.privateKeyPem();
        if ((pem == null || pem.isBlank()) && config.privateKeyLocation() != null && !config.privateKeyLocation().isBlank()) {
            pem = Files.readString(Path.of(config.privateKeyLocation()));
        }
        if (pem != null && !pem.isBlank()) {
            return fromPkcs8Pem(pem);
        }
        if (!config.allowEphemeralKey()) {
            throw new IllegalStateException("No JWT signing key configured. Set JWT_PRIVATE_KEY_LOCATION or "
                    + "JWT_PRIVATE_KEY_PEM (see deploy/scripts/generate-dev-secrets.sh).");
        }
        log.warn("Using an EPHEMERAL JWT signing key: tokens become invalid on restart. Local use only.");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    /** Reads a PKCS#8 PEM ("-----BEGIN PRIVATE KEY-----") and derives the public key from it. */
    static KeyPair fromPkcs8Pem(String pem) throws GeneralSecurityException {
        String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        KeyFactory factory = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) factory.generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(
                new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
        return new KeyPair(publicKey, privateKey);
    }
}
