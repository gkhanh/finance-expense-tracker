package com.financetracker.core.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestTokens;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Only valid access tokens from identity-service, for customers, open the API. */
class SecurityIntegrationTest extends IntegrationTestBase {

    @Test
    void validTokenOpensTheApi() {
        TestCustomer alice = newCustomer();
        assertThat(api.get("/api/accounts/me").bearer(alice.token()).send().status()).isEqualTo(200);
    }

    @Test
    void missingTokenIsRejected() {
        assertThat(api.get("/api/accounts/me").send().status()).isEqualTo(401);
    }

    @Test
    void expiredTokenIsRejected() {
        TestCustomer alice = newCustomer();
        String token = TestTokens.get().expired(alice.id(), alice.username(), clock.instant());
        assertThat(api.get("/api/accounts/me").bearer(token).send().status()).isEqualTo(401);
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        TestCustomer alice = newCustomer();
        String token = TestTokens.get().signedWithOtherKey(alice.id(), alice.username(), clock.instant());
        assertThat(api.get("/api/accounts/me").bearer(token).send().status()).isEqualTo(401);
    }

    @Test
    void tokenForAnotherAudienceOrIssuerIsRejected() {
        TestCustomer alice = newCustomer();
        TestTokens tokens = TestTokens.get();
        assertThat(api.get("/api/accounts/me").bearer(
                tokens.withAudience(alice.id(), alice.username(), clock.instant(), "other-app")).send().status())
                .isEqualTo(401);
        assertThat(api.get("/api/accounts/me").bearer(
                tokens.withIssuer(alice.id(), alice.username(), clock.instant(), "evil-issuer")).send().status())
                .isEqualTo(401);
    }

    @Test
    void tokenWithoutTheCustomerRoleIsForbidden() {
        TestCustomer alice = newCustomer();
        String token = TestTokens.get().withRoles(alice.id(), alice.username(), clock.instant(), List.of("FINANCE"));
        assertThat(api.get("/api/accounts/me").bearer(token).send().status()).isEqualTo(403);
    }

    @Test
    void healthIsPublic() {
        assertThat(api.get("/actuator/health/readiness").send().status()).isEqualTo(200);
    }
}
