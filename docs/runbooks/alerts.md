# Runbook: alerts

Rules: `deploy/prometheus/alerts.yml`. Dashboard: Grafana → Finance Tracker.

**First, for every alert**
1. Did a deployment just run? `cat deploy/.release`. If yes, [go back](deploy.md) first and search later.
2. What runs? `docker ps -a --filter name=finance-tracker`
3. Follow one failed request through all services with its `X-Request-Id`:
   ```bash
   for s in identity-service banking-core notification-service; do docker logs finance-tracker-$s-1 2>&1 | grep <id>; done
   ```

## Is money in danger?

| Alert | Money | How fast |
|---|---|---|
| `ReconciliationIssues` | **Maybe** | Today |
| `EventsDeadLettered` | Safe, but a wallet or email may be missing | Today |
| `PayoutsNeedAttention` | Safe: reserved, not lost | Hours |
| `ServiceDown`, `HighErrorRate` | Safe: transactions roll back | Now, customers notice |
| `OutboxStuck`, `SlowTransfers`, `EmailsDelayed` | Safe | Hours |
| `BackupFailed` | Safe today, not if the disk fails tonight | Today |

## Each alert

### ServiceDown
1. `docker logs --tail 100 finance-tracker-<service>-1`. A start that fails says why in the last lines.
2. `docker inspect -f '{{.State.OOMKilled}}' finance-tracker-<service>-1`: `true` means not enough memory.
3. Is Postgres healthy? All four services need it to start.

### HighErrorRate
1. Find `ERROR` in the log of the service named in the alert, then the request id of one failure.
2. All requests or one URL? The dashboard shows it.
3. A bank that is down is a 503 and counts here. Then the cause is outside.

### SlowTransfers
1. Dashboard, "connections waiting": above 0 means the pool is empty, so some transaction is slow.
2. Who waits for whom?
   ```sql
   SELECT pid, pg_blocking_pids(pid), now() - xact_start AS age, left(query, 80)
   FROM pg_stat_activity WHERE datname = 'core' AND state <> 'idle' ORDER BY age DESC;
   ```
3. Many transfers to one popular wallet wait for each other. That is by design (ADR-009), not a fault.

### OutboxStuck
1. Is Kafka healthy? `docker ps`. **Nothing is lost**: the rows wait in Postgres and go out when it is back.
2. Kafka is fine: the relay logs why publishing fails.
3. Never delete outbox rows to silence the alert. They are somebody's wallet or receipt.

### EventsDeadLettered
1. Read the message and the reason, which is in its headers. banking-core uses `<topic>.dlq`, the others
   `<topic>.<service>.dlq`:
   ```bash
   docker exec finance-tracker-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
     --topic <topic>.dlq --from-beginning --timeout-ms 5000 --formatter-property print.headers=true
   ```
2. Fix the cause and deploy it. Then send the event again by clearing `published_at` of its row in the
   producer's `outbox`. Every other consumer skips it, because it knows the event id.

### ReconciliationIssues
1. Back office → Operations. The kind says what to look for:

   | Kind | Usually |
   |---|---|
   | `MISSING_IN_LEDGER` | A webhook never came. The customer is waiting for this money |
   | `MISSING_AT_BANK` | We booked what the bank does not know. Serious: find out who wrote it |
   | `AMOUNT_MISMATCH` | Never normal |
   | `UNMATCHED_DEPOSIT` | Money for an account number that nobody has |
2. Run the [ledger checks](ledger-checks.md).
3. Correct with a **new entry**, never with `UPDATE`. Then resolve the issue with a note that says what you did.

### PayoutsNeedAttention
1. Back office → Operations shows the list and the last error.
2. Bank down: wait. The dispatcher tries again with the same key, so the bank pays once.
3. **Never refund by hand while the state is unknown.** If the bank has paid, the customer has the
   money twice. Ask the bank with the withdrawal id first.

### EmailsDelayed
```sql
-- database notification
SELECT status, attempts, last_error, count(*) FROM emails WHERE status <> 'SENT' GROUP BY 1, 2, 3;
```
`FAILED` emails are not tried again. After the mail server works, set them back to `PENDING` with `attempts = 0`.

### BackupFailed
`journalctl -u finance-tracker-backup`, then run `deploy/scripts/backup.sh` by hand. Full disk is the usual reason.
