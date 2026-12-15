# Runbook: backup and restore

Decision: [ADR-018](../adr/018-nightly-dumps-and-a-restore-drill.md).

**Last rehearsed: 2026-12-15 on a laptop.** Drill: 11 s. Full restore of a running system: worked,
ledger checks clean, 170 events sent again and all recognised as duplicates. The copy to S3 has not
run in a real AWS account yet.

| Promise | Value |
|---|---|
| Data that can be lost | Up to 24 hours (one backup per night) |
| Time to restore | Minutes for this amount of data, plus about 30 minutes for a new server |

## Every night (automatic)
`deploy/scripts/backup.sh` dumps the four databases and the avatars, writes checksums, keeps 7 days
on the server and copies to S3 (35 days). If it fails, the alert `BackupFailed` is sent.

## Every month: the drill
```bash
deploy/scripts/restore-drill.sh
```
It restores the newest backup into a temporary Postgres and runs the [ledger checks](ledger-checks.md).
It fails if the newest backup is older than two days, so it also finds a timer that stopped.

## Restore
1. **Stop and think.** Is it one wrong row? Then do not restore: correct it with a new entry. A
   restore throws away everything since the backup, for every customer.
2. Get the backup. Newest on the server: `ls deploy/backups`. From S3:
   ```bash
   aws s3 ls s3://$BACKUP_BUCKET/
   aws s3 cp --recursive s3://$BACKUP_BUCKET/<time> deploy/backups/<time>
   ```
3. New server: do the first setup in [deploy.md](deploy.md), then continue here.
4. Save what is there now, even if it is broken: `deploy/scripts/backup.sh`
5. Stop the services, not Postgres:
   ```bash
   docker stop finance-tracker-{caddy,web,identity-service,banking-core,notification-service,bank-simulator}-1
   ```
6. Restore. It refuses to run while something is still connected.
   ```bash
   deploy/scripts/restore.sh deploy/backups/<time> finance-tracker-postgres-1
   ```
7. Avatars: `docker cp` the tar into the started identity-service and unpack it in `/app/data/avatars`.
8. Start again: `deploy/scripts/deploy.sh $(cat deploy/.release)`
9. Check: [ledger checks](ledger-checks.md), then in the back office run the reconciliation for
   every day since the backup.

## What happens to the lost hours

| What | After the restore |
|---|---|
| Withdrawal the bank has already paid | The row is `REQUESTED` again, or missing. If it is there, it is sent again with the same idempotency key, and the bank answers with the payout it has: no double payout. If it is missing, reconciliation reports `MISSING_IN_LEDGER` |
| Deposit | The bank has it, we do not: `MISSING_IN_LEDGER` |
| Transfer between customers | Gone. Only the emails prove it. This is the real damage, and the reason why a real bank does not work with nightly backups |
| Events on their way | `restore.sh` marks the last 6 hours of the outbox as unsent; consumers skip what they know |
| Sessions | All ended. Otherwise refresh tokens that were replaced later would work again |
