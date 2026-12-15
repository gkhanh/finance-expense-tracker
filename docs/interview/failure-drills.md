# Failure drills

Reading "an outage of the mail server does not stop transfers" is easy to believe and easy to forget. Seeing
it is not. For each drill: **write down what you expect**, do it, look, explain the difference.

Setup once:
```bash
docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
```
Register two users on http://localhost:8080 (Alice and Bob, two browser profiles), and give Alice money on the
dashboard. Two shortcuts for this page:
```bash
sql() { docker exec -i finance-tracker-postgres-1 psql -U postgres -d "$1" -c "$2"; }
c=finance-tracker   # container names: $c-<service>-1
```

## 1. The mail service is dead
```bash
docker stop $c-notification-service-1
```
Alice sends Bob 10,000 ₫. *What works, what does not?* Then `docker start $c-notification-service-1` and open
http://localhost:8025.

<details><summary>What you should see</summary>

The transfer works at once; only the bell shows an error. After the start the feed entry and both emails
appear: Kafka kept the events, and the service continued where it had stopped.
**Idea:** failure isolation (ADR-014).
</details>

## 2. Kafka is dead
```bash
docker stop $c-kafka-1
```
Alice sends money again. *Does it work? Where is the event now?*
```bash
sql core "SELECT event_type, created_at, published_at FROM outbox ORDER BY created_at DESC LIMIT 3"
docker start $c-kafka-1
```
<details><summary>What you should see</summary>

The transfer works. Its event has an empty `published_at`. A moment after Kafka is back, it has a time, and the
email arrives. **Idea:** transactional outbox (ADR-004).
</details>

## 3. Every webhook arrives twice
```bash
deploy/scripts/chaos.sh duplicate
```
Alice: Add money → demo bank transfer of 50,000 ₫. *How much does she get?*
```bash
sql core "SELECT event_id, type, received_at FROM bank_webhooks ORDER BY received_at DESC LIMIT 3"
docker logs --since 2m $c-banking-core-1 2>&1 | grep -i webhook
deploy/scripts/chaos.sh off
```
<details><summary>What you should see</summary>

50,000 ₫, once. The log says `Duplicate bank webhook ... skipped`: the second insert found the row of the first.
**Idea:** inbox in the same transaction (ADR-012).
</details>

## 4. The bank pays, but we never hear it
```bash
deploy/scripts/chaos.sh slow
```
Alice withdraws 20,000 ₫. *Is she refunded after the timeout? Is she paid twice?*
```bash
sql core "SELECT status, attempts, next_attempt_at FROM withdrawals ORDER BY created_at DESC LIMIT 1"
sql banksim "SELECT id, status FROM payouts ORDER BY created_at DESC LIMIT 2"
deploy/scripts/chaos.sh off
```
<details><summary>What you should see</summary>

The call times out after 5 seconds, so for us the answer is unknown and the money stays reserved. The bank
has **one** payout. Its webhook then completes the withdrawal, even though the HTTP call never succeeded.
**Idea:** unknown is not failed; the key is the withdrawal id (ADR-013).
</details>

## 5. The payout fails
`deploy/scripts/chaos.sh fail`, Alice withdraws 20,000 ₫. *What does her history show?* Then `off`.
<details><summary>What you should see</summary>

Two lines: −20,000 and, seconds later, +20,000. Nothing was deleted. A failed withdrawal is a second entry that
mirrors the first. **Idea:** append-only ledger, reversing entry.
</details>

## 6. A webhook is lost for good
`deploy/scripts/chaos.sh lose`, then a demo bank transfer of 77,000 ₫, then `off`. *Who notices, and when?*
Register a third user, then `deploy/scripts/set-role.sh <name> FINANCE`, sign in as that user, open Operations and run
today's reconciliation.
<details><summary>What you should see</summary>

Alice never gets the money by herself. Reconciliation finds a line at the bank without an entry:
`MISSING_IN_LEDGER`, 77,000 ₫. A person has to decide. **Idea:** compare with a book that somebody else
keeps (ADR-015).
</details>

## 7. Rewrite history
```bash
docker exec $c-postgres-1 psql -U core_app -d core -c "UPDATE postings SET amount = 1"
docker exec $c-postgres-1 psql -U core_app -d core -c "ALTER TABLE postings DISABLE TRIGGER USER"
docker exec $c-postgres-1 psql -U core_owner -d core -c "UPDATE postings SET amount = 1"
```
*Three refusals. Are they the same one?*
<details><summary>What you should see</summary>

1 and 2: `permission denied` and `must be owner`. 3: the owner has the right, and the **trigger** stops it. Two
locks for two kinds of people (ADR-019).
</details>

## 8. Kill the bank's partner in the middle
Alice withdraws 20,000 ₫, and within two seconds: `docker kill $c-banking-core-1`. Wait ten seconds, then
`docker start $c-banking-core-1`. *Where was the money in between?*
<details><summary>What you should see</summary>

Reserved, in `WITHDRAWALS_IN_TRANSIT`. After the start the dispatcher finds the row again, or the bank sends its webhook
again because nobody answered. It ends as `COMPLETED`, once.
**Idea:** state in the database, not in memory.
</details>

## 9. Follow one request
Send money, take `X-Request-Id` from the response in the browser's developer tools (Network tab), then:
```bash
for s in identity-service banking-core notification-service; do docker logs $c-$s-1 2>&1 | grep <id>; done
```
*Where does it stop?* <details><summary>What you should see</summary>

The request in banking-core, and the event in notification-service, seconds later, on another machine as far
as the code knows. **Idea:** correlation id in the outbox and the Kafka header (M5).
</details>

## 10. Everything at once
```bash
deploy/scripts/load-test.sh up && deploy/scripts/load-test.sh run target
docker stop ft-load-kafka-1      # in another terminal, after a minute. Then start it again
```
*Which numbers get worse?* Compare with [scaling.md](../learn/scaling.md), then `deploy/scripts/load-test.sh down`.
