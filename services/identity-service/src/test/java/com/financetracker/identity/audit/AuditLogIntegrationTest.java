package com.financetracker.identity.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.IntegrationTestBase;
import com.financetracker.identity.support.TestApi.Response;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AuditLogIntegrationTest extends IntegrationTestBase {

    /** Roles are given in the database only (deploy/scripts/set-role.sh); the next login has it. */
    private String tokenOf(String role) {
        LoggedIn session = registerAndLogin();
        jdbc.sql("UPDATE users SET role = :role WHERE id = :id").param("role", role)
                .param("id", session.user().id()).update();
        return login(session.user(), session.totpSecret()).accessToken();
    }

    private List<String> events(Response response) {
        assertThat(response.status()).as(response.toString()).isEqualTo(200);
        List<String> events = new ArrayList<>();
        response.json().forEach(entry -> events.add(entry.path("event").asString()));
        return events;
    }

    @Test
    void anAdminReadsOneUsersEventsNewestFirstAndInPages() {
        String admin = tokenOf("ADMIN");
        String username = registerAndLogin().user().username();

        Response all = api.get("/api/admin/audit-log?username=" + username.toUpperCase()).bearer(admin).send();
        List<String> events = events(all);
        assertThat(events).hasSizeGreaterThan(2).endsWith("REGISTERED");
        assertThat(all.json()).allSatisfy(entry ->
                assertThat(entry.path("username").asString()).isEqualTo(username));

        Response first = api.get("/api/admin/audit-log?limit=1&username=" + username).bearer(admin).send();
        JsonNode newest = first.json().get(0);
        Response rest = api.get("/api/admin/audit-log?username=" + username + "&before=" + newest.path("id").asLong())
                .bearer(admin).send();
        assertThat(events(rest)).isEqualTo(events.subList(1, events.size()));
    }

    @Test
    void onlyAdminsMayRead() {
        assertThat(api.get("/api/admin/audit-log").send().status()).isEqualTo(401);
        assertThat(api.get("/api/admin/audit-log").bearer(registerAndLogin().accessToken()).send().status())
                .isEqualTo(403);
        assertThat(api.get("/api/admin/audit-log").bearer(tokenOf("FINANCE")).send().status()).isEqualTo(403);
        assertThat(api.get("/api/admin/audit-log?limit=1000").bearer(tokenOf("ADMIN")).send().status()).isEqualTo(400);
    }
}
