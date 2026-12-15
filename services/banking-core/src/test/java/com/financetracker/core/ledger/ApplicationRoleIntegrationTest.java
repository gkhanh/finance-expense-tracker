package com.financetracker.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** What a bug or an SQL injection could do at most: the rights of core_app. */
class ApplicationRoleIntegrationTest extends IntegrationTestBase {

    @Autowired
    TransactionTemplate transactions;

    private void asApplication(String sql) {
        transactions.executeWithoutResult(tx -> {
            jdbc.sql("SET LOCAL ROLE core_app").update();
            jdbc.sql(sql).update();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE postings SET amount = amount * 2",
            "DELETE FROM journal_entries",
            "TRUNCATE postings",
            "UPDATE admin_actions SET details = 'nothing to see'",
            "ALTER TABLE postings DISABLE TRIGGER USER",
            "DROP TRIGGER postings_append_only ON postings",
            "ALTER TABLE accounts DROP CONSTRAINT accounts_balance_not_negative",
            "DROP TABLE postings",
            "CREATE TABLE mine (id INT)"})
    void theApplicationCannotTouchTheHistoryOrTheRules(String sql) {
        assertThatThrownBy(() -> asApplication(sql)).rootCause()
                .hasMessageMatching("(?s)ERROR: (permission denied|must be owner).*");
    }

    @Test
    void itCanDoItsWork() {
        TestCustomer customer = fundedCustomer(10_000);
        asApplication("UPDATE accounts SET version = version + 1 WHERE owner_id = '" + customer.id() + "'");
        asApplication("DELETE FROM idempotency_keys WHERE created_at < '2000-01-01'");
        assertThat(balance(customer)).isEqualTo(10_000);
    }
}
