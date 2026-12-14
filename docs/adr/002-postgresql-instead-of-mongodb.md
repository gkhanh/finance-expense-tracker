# ADR-002: PostgreSQL instead of MongoDB

- **Status:** Accepted (2026-12-13)

## Context
The expense tracker stored everything in a single, standalone MongoDB. Finance Tracker's core operation
is "move money between two accounts and record it", which needs:

- **Multi-row atomicity**: debit, credit and journal entry commit together or not at all.
- **Row-level locking** to stop two concurrent transfers from spending the same money.
- **Constraints in the database**, as a last line of defence against application bugs:
  `CHECK (balance >= 0)`, `UNIQUE (user_id, idempotency_key)`, foreign keys, and a trigger that
  forbids changing ledger rows.
- **Aggregations** such as "sum of postings per account", for invariant checks and reconciliation.

## Decision
Use **PostgreSQL 16** for every service, one database per service, with schema migrations in
**Flyway** (versioned SQL files in the repo, applied at startup).

## Alternatives considered
- **Keep MongoDB.** Multi-document transactions exist, but only on a replica set (the old setup
  was standalone, so it had none). Constraints like `CHECK (balance >= 0)` and append-only
  ledger rows would live only in application code. The old app even used a startup job to
  delete duplicate users because there was no unique index. For a ledger, the database should
  refuse invalid states on its own.
- **MySQL.** Also fine. Postgres was chosen for deferrable constraints (check "entry sums to 0"
  at commit time), `SELECT ... FOR UPDATE SKIP LOCKED` (used by the outbox relay and job
  queues), partial indexes, and strong RDS support.
- **A dedicated ledger database (e.g. TigerBeetle).** Very fast, built for exactly this
  problem, but one more system to run and learn. Interesting for the 100× discussion.

## Consequences
- ✅ Transfers, idempotency and the ledger rely on ACID transactions and constraints that the
  database itself enforces.
- ✅ Maps to Amazon RDS for the scale test (Multi-AZ, automated backups, read replicas).
- ⚠️ The old MongoDB demo data is not migrated; demo users re-register.
- ⚠️ Schema changes need migrations. Flyway runs them in order, and they are reviewed like code.
