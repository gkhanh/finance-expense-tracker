package com.financetracker.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import org.junit.jupiter.api.Test;

/** Regression tests for old bug #8: every error was a 500 that leaked the exception message. */
class ErrorHandlingIntegrationTest extends IntegrationTestBase {

    @Test
    void malformedJsonIs400WithoutInternals() {
        Response response = api.post("/api/auth/login").rawJson("{\"login\": ").send();

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.headers().getContentType()).hasToString("application/problem+json");
        assertThat(response.text()).doesNotContain("Exception").doesNotContain("jackson").doesNotContain("trace");
    }

    @Test
    void unknownRouteIs404ForASignedInUser() {
        LoggedIn session = registerAndLogin();
        Response response = api.get("/api/does-not-exist").bearer(session.accessToken()).send();

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.json().path("status").asInt()).isEqualTo(404);
    }

    @Test
    void errorsCarryAMachineReadableCode() {
        Response response = api.post("/api/auth/login")
                .json(java.util.Map.of("login", unique("ghost"), "password", "Wr0ng!Password")).send();

        assertThat(response.json().path("code").asString()).isEqualTo("invalid_credentials");
        assertThat(response.json().path("detail").asString()).isEqualTo("Invalid username or password.");
    }

    @Test
    void requestIdIsEchoedWhenSafeAndReplacedWhenNot() {
        Response safe = api.get("/.well-known/jwks.json").header("X-Request-Id", "req-12345678").send();
        Response unsafe = api.get("/.well-known/jwks.json").header("X-Request-Id", "bad id <script>alert(1)</script>").send();

        assertThat(safe.headers().getFirst("X-Request-Id")).isEqualTo("req-12345678");
        assertThat(unsafe.headers().getFirst("X-Request-Id")).matches("[0-9a-f-]{36}");
    }
}
