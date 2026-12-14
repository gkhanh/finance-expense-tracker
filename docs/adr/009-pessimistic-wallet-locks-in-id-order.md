# ADR-009: Pessimistic wallet locks, taken in ascending id order

- **Status:** Accepted (2026-12-14)

## Context
Two transfers that touch the same wallet must not both read the same balance: if Alice has
100,000 ₫ and sends 80,000 ₫ to Bob and 80,000 ₫ to Carol at the same moment, one of them must
fail. Also, the daily limit (100M ₫ a day) must be checked against a total that no parallel
transfer can change during the check.

Transfers go in both directions: Alice → Bob and Bob → Alice can run at the same moment.

## Decision
- `Ledger.post()` locks every wallet of an entry with `SELECT ... FOR UPDATE`, **one row at a
  time, in ascending id order**. The order is `UUID.toString()`, which is the order Postgres
  uses for `uuid` values. Every transaction asks for locks in one global order, so no cycle of
  waits can form: **no deadlock**.
- The balance check, the daily-limit check and the balance update all happen **after** the
  lock, inside the same transaction (READ COMMITTED isolation).
- The ledger reads the clock after the lock, so `created_at` follows lock order. A statement
  sorted by time then shows each wallet's running balance in the order it really changed.
- System accounts are never locked (ADR-008).

## Alternatives considered
- **Optimistic locking (`version` column, retry on conflict).** No waiting, but under
  contention (a popular merchant, a payday) most attempts fail and retry, and every caller
  needs retry logic. Transfers are short (a few ms), so waiting on a lock is cheaper than
  retrying.
- **SERIALIZABLE isolation.** Postgres detects the conflict for us, but it reports it as a
  serialization failure that the application must retry, for the same cost as optimistic
  locking. It also aborts transactions that only *might* conflict.
- **Lock both rows in one `SELECT ... WHERE id IN (a, b) FOR UPDATE`.** Postgres does not
  guarantee the order in which it locks the rows of one statement, so two such statements
  can still deadlock. Taking the locks one by one makes the order explicit.
- **Atomic `UPDATE ... SET balance = balance - x WHERE balance >= x`.** No explicit lock and
  one round trip, but the daily limit and the `balance_after` of the statement line need the
  balance before the update, and there would be one more code path to keep correct.

## Consequences
- ✅ Proven by `TransferConcurrencyIntegrationTest`: 1,000 random transfers from 32 threads
  over 10 wallets, with no deadlock, no 5xx, no negative balance and the total unchanged.
- ✅ Simple code: no retry loops.
- ⚠️ Transfers into one very busy wallet queue behind its lock. One row can take a few hundred
  transfers per second, far above the target load.
- ⚠️ The lock order must stay the same in every module that locks wallets. It is in one
  place, `Ledger.LOCK_ORDER`, and nothing else locks wallets.
