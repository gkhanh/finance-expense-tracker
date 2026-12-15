package com.financetracker.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.core.support.TestApi.Response;
import org.junit.jupiter.api.Test;

/** The names the alerts in deploy/prometheus depend on: renaming one silently disables its alert. */
class MetricsIntegrationTest extends IntegrationTestBase {

    @Test
    void whatTheAlertsWatchIsExported() {
        transfer(fundedCustomer(5_000), newCustomer(), 1_000);

        Response metrics = api.get("/actuator/prometheus").send();

        assertThat(metrics.status()).isEqualTo(200);
        assertThat(metrics.text())
                .contains("outbox_oldest_age_seconds{application=\"banking-core\"}")
                .contains("recon_issues_open{application=\"banking-core\"}")
                .contains("withdrawals_attention{application=\"banking-core\"}")
                .contains("events_dead_lettered_total{application=\"banking-core\",topic=\"identity.events\"}")
                .containsPattern("http_server_requests_seconds_bucket\\{[^}]*uri=\"/api/transfers\"[^}]*}")
                .contains("kafka_consumer_fetch_manager_records_lag");
    }
}
