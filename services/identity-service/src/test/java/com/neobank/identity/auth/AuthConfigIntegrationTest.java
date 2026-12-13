package com.neobank.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.neobank.identity.support.FakeGoogle;
import com.neobank.identity.support.IntegrationTestBase;
import com.neobank.identity.support.TestApi.Response;
import org.junit.jupiter.api.Test;

class AuthConfigIntegrationTest extends IntegrationTestBase {

    @Test
    void publishesTheGoogleClientIdWithoutAuthentication() {
        Response response = api.get("/api/auth/config").send();

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.field("googleClientId")).isEqualTo(FakeGoogle.CLIENT_ID);
    }
}
