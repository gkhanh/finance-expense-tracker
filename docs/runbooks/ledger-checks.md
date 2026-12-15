# Runbook: is the money right?

```bash
docker exec -i finance-tracker-postgres-1 sh -c 'psql -U $POSTGRES_USER -d core' < deploy/scripts/ledger-checks.sql
```
Every query must return **no rows**. The database already enforces 1 and the sign of 2 for every
commit, so a row here means that somebody changed data around the application, or a restore went wrong.

| Problem | Means | Do |
|---|---|---|
| `unbalanced entry` | Money appeared or disappeared | Freeze nothing yet; find out who had database access. Never edit the entry |
| `wrong balance` | The stored balance is not the sum of its postings | The postings are the truth. Freeze the customer, find the cause, then correct the stored balance |
| `in transit` | Reserved money without an open withdrawal, or the reverse | Compare `withdrawals` with the entries `WITHDRAWAL_*` of the same id |
| `transfer without entry`, `withdrawal without entry` | A business row without its booking | Should be impossible (same transaction). Look for a manual change |

These checks only prove that our books agree **with themselves**. Whether they agree with the bank
is what the reconciliation in the back office says.

A correction is always a new entry with postings that sum to zero, never an `UPDATE`.
