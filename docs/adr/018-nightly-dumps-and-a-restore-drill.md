# ADR-018: Nightly logical dumps and a restore drill

- **Status:** Accepted (2026-12-15)

## Context
All data is in one Postgres on one server. Disks fail, and people delete the wrong thing. The
project runs with play money and one person; a bank would have rules that allow almost no loss.

## Decision
1. `pg_dump` of each database every night, checksums, a copy in S3. The server may write to the bucket
   but not delete from it.
2. The same `restore.sh` is used in an emergency and by `restore-drill.sh`, which restores into a
   temporary container and runs the ledger checks.
3. After a restore, the last hours of the outbox are sent again and all sessions are ended.

## Alternatives considered
- **Continuous WAL archiving (pgBackRest, WAL-G) or RDS with point-in-time recovery.** Loses seconds
  instead of a day. **This is what a system with real money needs.** Here it would be one more
  component to run, or twice the monthly cost. The M6 stack uses RDS.
- **Snapshots of the disk (EBS).** Simple and fast. But a snapshot of a damaged database is damaged, and
  it cannot be checked on a laptop.
- **Nothing but the dump.** Most backups that turn out to be useless were never restored before.

## Consequences
- ✅ Restoring is a rehearsed command with a measured time, not a hope.
- ✅ Idempotent consumers and idempotency keys make the restore safe: events and payouts may repeat.
- ⚠️ Up to 24 hours of transfers between customers can be lost for good.
- ⚠️ The databases are dumped one after another. Data of the seconds in between can differ between
  services; sending events again closes most of it.
