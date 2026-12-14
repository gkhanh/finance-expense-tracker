# ADR-013: Withdrawals as a state machine with a claim-then-call payout dispatcher

- **Status:** Accepted (2026-12-14)

## Context
A withdrawal sends real money out through the partner bank, a system we do not control. Its
API can be slow, time out after doing the work, fail with 5xx, reject the payout, or tell us the
result by a webhook that arrives before, after or instead of its HTTP answer. The two failures
that must never happen: **paying out twice**, and **losing the customer's money** (debited but
never paid and never returned). A third: spending the same money twice while the bank works.

## Decision
1. **Reserve first.** The request posts `WITHDRAWAL_RESERVED` (debit the wallet, credit the
   `WITHDRAWALS_IN_TRANSIT` liability) and inserts the row `REQUESTED`, in the idempotency
   transaction, under the wallet lock. The money cannot be spent again; the ledger shows where
   it is.
2. **Claim, commit, then call.** A dispatcher (every second, ShedLock) claims due `REQUESTED`
   rows with one `UPDATE ... WHERE id IN (SELECT ... FOR UPDATE SKIP LOCKED) RETURNING *`,
   which also bumps `attempts` and sets `next_attempt_at` (backoff 2^n s, max 5 min). That
   commits **before** the HTTP call: no transaction or row lock is held while the bank thinks.
3. **One idempotency key for the payout, on every attempt: the withdrawal id.** After a
   timeout we cannot know whether the bank has the payout; the retry with the same key returns
   the existing payout instead of creating a second.
4. **Three answers, three reactions.** 2xx → `SENT`. 4xx (except 401/408/429) → `FAILED` and
   `WITHDRAWAL_REVERSED` (money back). Timeout / 5xx / connection error → **unknown**: do
   nothing, retry later. "Unknown" is never treated as "failed", because returning money that
   the bank actually paid out is a loss.
5. **Final states only through conditional updates.**
   `UPDATE withdrawals SET status = :final ... WHERE id = :id AND status IN ('REQUESTED','SENT')
   RETURNING *`. Only the caller that gets the row back posts the ledger entry
   (`WITHDRAWAL_SETTLED`: in transit → settlement; or `WITHDRAWAL_REVERSED`) and writes the
   event. A webhook that overtakes the HTTP answer finishes a `REQUESTED` row; the late 2xx then
   updates nothing (`WHERE status = 'REQUESTED'`). A contradicting late webhook finds a final row
   and changes nothing. `UNIQUE (type, reference_id)` on journal entries backs this up.
6. **A stuck job** asks the bank (`GET /v1/payouts/{id}`) about rows `SENT` for over 10
   minutes, in case the webhook never arrives. A `REQUESTED` row is never failed without the
   bank's answer; it keeps being retried and will appear on the admin screen (M4).

## Alternatives considered
- **Call the bank inside the request transaction.** Holds a DB connection and the wallet lock
  for as long as the bank takes; a slow bank exhausts the pool and blocks the customer's other
  payments. And a crash after the bank call but before commit loses the record of a real payout.
- **Debit only when the bank confirms.** The customer could spend the money again meanwhile,
  and then the payout overdraws the wallet.
- **A new idempotency key per attempt.** Simpler bookkeeping, but every timeout-then-retry can
  become a second payout: exactly the bug to avoid.
- **A workflow engine (Temporal, Camunda) or a saga framework.** Durable timers and retries out
  of the box, but a new piece of infrastructure to run and learn; the state machine here is four
  states in one table. Worth it once flows have many steps and human tasks.
- **Optimistic version column instead of status-conditional updates.** Works, but the status
  condition states the business rule directly ("only from a non-final state") and needs no
  retry loop.

## Consequences
- ✅ No double payout and no lost money in every failure case of the design table, each with a
  test in `WithdrawalIntegrationTest`.
- ✅ The in-transit account always shows money that left wallets but not yet the bank.
- ⚠️ A withdrawal is not instant: dispatcher interval + bank settle time + webhook delivery.
- ⚠️ A bank that keeps answering 5xx leaves rows `REQUESTED` with growing backoff; they need
  operational visibility (admin screen and alerts in M4/M5).
- ⚠️ Correctness depends on the bank honouring idempotency keys; for a real bank this is a
  contract requirement to check, and reconciliation (M4) is the safety net.
