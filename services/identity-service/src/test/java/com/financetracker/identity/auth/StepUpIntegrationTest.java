package com.financetracker.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class StepUpIntegrationTest extends IntegrationTestBase {

    private Response stepUp(String accessToken, String code) {
        return api.post("/api/users/me/step-up").bearer(accessToken).json(Map.of("code", code)).send();
    }

    private static JsonNode claims(String jwt) {
        String payload = new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
        return JsonMapper.builder().build().readTree(payload);
    }

    @Test
    void aFreshCodeGivesATokenWithTheCurrentMfaTime() {
        LoggedIn session = registerAndLogin();
        clock.advance(Duration.ofMinutes(10));
        String code = nextTotpCode(session.totpSecret());

        Response response = stepUp(session.accessToken(), code);

        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        JsonNode claims = claims(response.field("accessToken"));
        assertThat(claims.path("sub").asString()).isEqualTo(session.user().id().toString());
        assertThat(claims.path("mfa_at").asLong()).isEqualTo(clock.instant().getEpochSecond());
        assertThat(auditCount(session.user().id(), "STEP_UP_OK")).isEqualTo(1);
    }

    @Test
    void aWrongCodeIsRefused() {
        LoggedIn session = registerAndLogin();
        String right = nextTotpCode(session.totpSecret());
        String wrong = right.equals("000000") ? "111111" : "000000";

        Response response = stepUp(session.accessToken(), wrong);

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.field("code")).isEqualTo("invalid_code");
        assertThat(auditCount(session.user().id(), "STEP_UP_FAILED")).isEqualTo(1);
    }

    @Test
    void aCodeAlreadyUsedCannotBeReplayed() {
        LoggedIn session = registerAndLogin();
        String code = nextTotpCode(session.totpSecret());
        assertThat(stepUp(session.accessToken(), code).status()).isEqualTo(200);

        assertThat(stepUp(session.accessToken(), code).status()).isEqualTo(401);
    }

    @Test
    void stepUpNeedsASignedInUser() {
        Response response = api.post("/api/users/me/step-up").json(Map.of("code", "123456")).send();

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void guessingIsRateLimited() {
        LoggedIn session = registerAndLogin();
        int status = 0;
        for (int i = 0; i < 12 && status != 429; i++) {
            status = stepUp(session.accessToken(), "000000").status();
        }
        assertThat(status).isEqualTo(429);
    }
}
