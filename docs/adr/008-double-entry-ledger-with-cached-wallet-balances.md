# ADR-008: Double-entry ledger with cached wallet balances and uncached system accounts

- **Status:** Accepted (2026-12-14)

## Context
banking-core must answer two questions, always and exactly:

1. "How much can this customer spend right now?" (every transfer, every balance screen)
2. "Why is the balance this number?" (support, reconciliation, audits, disputes)

A single `balance` column answers (1) but not (2): once it is overwritten, the history is gone,
and one bug silently creates or destroys money. A list of "transactions" with one amount each
answers (2) for one account, but a transfer touches two accounts, and nothing guarantees that
what left one arrived in the other.

## Decision
**Double-entry bookkeeping** (see `docs/02-money-flow.md`):

- Every money movement is one `journal_entries` row with ≥ 2 `postings`. Debit = positive,
  credit = negative, and the postings of an entry **sum to zero**. Money is moved, never
  created or destroyed.
- The ledger is **append-only**. DB triggers reject UPDATE, DELETE and TRUNCATE; a mistake is
  fixed with a reversing entry, so the mistake and its fix both stay visible.
- A **deferred constraint trigger** checks at COMMIT that every entry touched is balanced. It
  must be deferred, because the postings of one entry are inserted one by one.
- `UNIQUE (type, reference_id)` on entries: one entry per business event, a last guard
  against double posting.
- **Wallets cache their balance** (`accounts.balance`, `CHECK (balance >= 0)`), updated in the
  same transaction as the postings. Each posting also stores `balance_after`, so a statement
  shows a running balance without summing history.
- **System accounts** (`BANK_SETTLEMENT`, `WITHDRAWALS_IN_TRANSIT`) have **no cached balance
  and are never locked**. Every deposit and withdrawal touches them; a cached balance would
  have to be locked and updated by every one of those transactions, which would serialise the
  whole bank on one row (the "hot account" problem). Their balance is the sum of their
  postings, computed when reconciliation needs it (M4).

## Alternatives considered
- **Balance column only.** Simplest and fastest, but no audit trail and no way to detect a bug
  that loses money. Not acceptable for money.
- **Compute every balance from postings, cache nothing.** Always correct, but a balance read
  scans the account's whole history, and "is there enough money?" needs a lock that covers
  rows not yet inserted. The cache plus a row lock answers it with one indexed row.
- **Event sourcing with snapshots.** The same idea (an append-only log plus a derived state)
  with more machinery: event store, projections, replays. Double entry is the accounting form
  of that idea and adds the zero-sum check that event sourcing does not give.
- **Cached balances on system accounts, sharded into N sub-accounts.** This is the usual fix
  when a hot account must have a balance. Not needed while nothing has to check the system
  accounts' balance before posting.

## Consequences
- ✅ Every balance is explained by its postings: cached balance = −(sum of postings) is an
  invariant that tests check after 1,000 concurrent transfers.
- ✅ Three independent guards: the Java `Ledger`, the DB triggers and the DB CHECK.
- ✅ Deposits and withdrawals in M3 only lock the customer's wallet, never a shared row.
- ⚠️ Every movement writes ≥ 3 rows (entry + 2 postings) plus a balance update. Fine at about
  100 transfers/s; at much higher volume, postings would be partitioned by month.
- ⚠️ System-account balances are not instantly available; reconciliation computes them.
- ⚠️ Corrections are new entries, never edits. Support tooling must be built around that.
