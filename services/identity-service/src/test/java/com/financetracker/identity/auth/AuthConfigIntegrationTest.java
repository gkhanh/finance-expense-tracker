package com.financetracker.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.FakeGoogle;
import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import org.junit.jupiter.api.Test;

class AuthConfigIntegrationTest extends IntegrationTestBase {

    @Test
    void publishesTheGoogleClientIdWithoutAuthentication() {
        Response response = api.get("/api/auth/config").send();

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.field("googleClientId")).isEqualTo(FakeGoogle.CLIENT_ID);
    }
}
