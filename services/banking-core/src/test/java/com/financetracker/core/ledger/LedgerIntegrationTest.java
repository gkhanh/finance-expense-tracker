package com.financetracker.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.financetracker.core.support.IntegrationTestBase;
import com.financetracker.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** The ledger's rules, enforced by the code and, independently, by the database. */
class LedgerIntegrationTest extends IntegrationTestBase {

    @Autowired
    Ledger ledger;

    @Autowired
    TransactionTemplate transactions;

    private PostedEntry post(EntryType type, UUID reference, List<Leg> legs) {
        return transactions.execute(tx -> ledger.post(type, reference, legs));
    }

    private UUID settlement() {
        return ledger.systemAccount(AccountType.BANK_SETTLEMENT);
    }

    @Nested
    class Posting {

        @Test
        void entryUpdatesCachedBalancesAndRunningBalance() {
            TestCustomer alice = newCustomer();
            UUID wallet = walletId(alice);

            PostedEntry entry = post(EntryType.SANDBOX_TOP_UP, UUID.randomUUID(), List.of(
                    Leg.debit(settlement(), Money.vnd(70_000), "in"),
                    Leg.credit(wallet, Money.vnd(70_000), "in")));

            assertThat(entry.balanceOf(wallet)).isEqualTo(Money.vnd(70_000));
            assertThat(balance(alice)).isEqualTo(70_000);
            assertThat(ledgerBalance(wallet)).isEqualTo(70_000);
            assertThat(jdbc.sql("SELECT balance_after FROM postings WHERE account_id = :a").param("a", wallet)
                    .query(Long.class).single()).isEqualTo(70_000L);
        }

        @Test
        void overdraftIsRejectedAndNothingIsWritten() {
            TestCustomer alice = fundedCustomer(10_000);
            TestCustomer bob = newCustomer();
            UUID reference = UUID.randomUUID();

            assertThatThrownBy(() -> post(EntryType.P2P_TRANSFER, reference, List.of(
                    Leg.debit(walletId(alice), Money.vnd(10_001), "out"),
                    Leg.credit(walletId(bob), Money.vnd(10_001), "in"))))
                    .isInstanceOf(InsufficientFundsException.class);

            assertThat(balance(alice)).isEqualTo(10_000);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE reference_id = :r").param("r", reference)
                    .query(Long.class).single()).isZero();
        }

        @Test
        void unbalancedLegsAreRejected() {
            TestCustomer alice = newCustomer();
            assertThatThrownBy(() -> post(EntryType.SANDBOX_TOP_UP, UUID.randomUUID(), List.of(
                    Leg.debit(settlement(), Money.vnd(100), "in"),
                    Leg.credit(walletId(alice), Money.vnd(99), "in"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void sameBusinessEventCannotBePostedTwice() {
            TestCustomer alice = newCustomer();
            UUID reference = UUID.randomUUID();
            List<Leg> legs = List.of(Leg.debit(settlement(), Money.vnd(100), "in"), Leg.credit(walletId(alice), Money.vnd(100), "in"));
            post(EntryType.SANDBOX_TOP_UP, reference, legs);

            assertThatThrownBy(() -> post(EntryType.SANDBOX_TOP_UP, reference, legs))
                    .isInstanceOf(DuplicateEntryException.class);
            assertThat(balance(alice)).isEqualTo(100);
        }

        @Test
        void openingAWalletTwiceKeepsOneWallet() {
            UUID owner = UUID.randomUUID();
            Wallet first = ledger.openWallet(owner);
            Wallet second = ledger.openWallet(owner);
            assertThat(second.id()).isEqualTo(first.id());
            assertThat(jdbc.sql("SELECT COUNT(*) FROM accounts WHERE owner_id = :o").param("o", owner)
                    .query(Long.class).single()).isEqualTo(1L);
        }
    }

    /** Even SQL that bypasses the Ledger class cannot break the books. */
    @Nested
    class DatabaseGuards {

        @Test
        void postingsCannotBeUpdatedDeletedOrTruncated() {
            TestCustomer alice = fundedCustomer(5_000);
            UUID wallet = walletId(alice);

            assertThatThrownBy(() -> jdbc.sql("UPDATE postings SET amount = -1 WHERE account_id = :a").param("a", wallet).update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
            assertThatThrownBy(() -> jdbc.sql("DELETE FROM postings WHERE account_id = :a").param("a", wallet).update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
            assertThatThrownBy(() -> jdbc.sql("TRUNCATE postings CASCADE").update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
            assertThatThrownBy(() -> jdbc.sql("DELETE FROM journal_entries").update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
            assertThat(ledgerBalance(wallet)).isEqualTo(5_000);
        }

        // The balance check is a DEFERRED constraint trigger: it runs at COMMIT, after every
        // posting of the entry is in, so Spring reports it as a failed commit.
        @Test
        void unbalancedEntryFailsAtCommit() {
            TestCustomer alice = newCustomer();
            UUID entry = UUID.randomUUID();
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
                insertEntry(entry);
                insertPosting(entry, walletId(alice), -500);   // money from nowhere
            })).isInstanceOf(TransactionSystemException.class).rootCause().hasMessageContaining("not balanced");
            assertThat(jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE id = :id").param("id", entry)
                    .query(Long.class).single()).isZero();
        }

        @Test
        void entryWithoutPostingsFailsAtCommit() {
            UUID entry = UUID.randomUUID();
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> insertEntry(entry)))
                    .isInstanceOf(TransactionSystemException.class).rootCause().hasMessageContaining("not balanced");
        }

        @Test
        void negativeWalletBalanceIsRejected() {
            TestCustomer alice = newCustomer();
            assertThatThrownBy(() -> jdbc.sql("UPDATE accounts SET balance = -1 WHERE id = :id")
                    .param("id", walletId(alice)).update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("accounts_balance_not_negative");
        }

        @Test
        void postingInAnotherCurrencyThanItsAccountIsRejected() {
            TestCustomer alice = newCustomer();
            UUID entry = UUID.randomUUID();
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
                insertEntry(entry);
                jdbc.sql("INSERT INTO postings (id, entry_id, account_id, amount, currency, description, created_at) "
                                + "VALUES (:id, :e, :a, 1, 'USD', 'x', now())")
                        .param("id", UUID.randomUUID()).param("e", entry).param("a", walletId(alice)).update();
            })).isInstanceOf(DataAccessException.class).hasMessageContaining("postings_account_currency_fk");
        }

        private void insertEntry(UUID id) {
            jdbc.sql("INSERT INTO journal_entries (id, type, reference_id, created_at) VALUES (:id, 'P2P_TRANSFER', :r, :t)")
                    .param("id", id).param("r", UUID.randomUUID()).param("t", java.time.OffsetDateTime.now()).update();
        }

        private void insertPosting(UUID entry, UUID account, long amount) {
            jdbc.sql("INSERT INTO postings (id, entry_id, account_id, amount, currency, description, created_at) "
                            + "VALUES (:id, :e, :a, :amount, 'VND', 'x', :t)")
                    .param("id", UUID.randomUUID()).param("e", entry).param("a", account).param("amount", amount)
                    .param("t", java.time.OffsetDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC)).update();
        }
    }
}
