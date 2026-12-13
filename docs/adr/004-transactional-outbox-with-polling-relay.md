# ADR-004: Transactional outbox with a polling relay

- **Status:** Accepted (2026-12-13)

## Context
When a user registers, two things must happen: the user row is saved in identity's database,
and banking-core must learn about it (to open a wallet) through Kafka. These are two different
systems, and there is no transaction that spans both:

- Save, then publish: if the process dies between the two, the user exists but nobody hears
  about it. The user never gets a wallet.
- Publish, then save: if the save fails (duplicate email), the world hears about a user that
  does not exist.
- Publish inside the DB transaction: Kafka has accepted the message even if the transaction
  then rolls back.

The same problem returns in every service that changes data and emits an event (transfers,
withdrawals...), so the solution must be a reusable pattern.

## Decision
**Transactional outbox.** The service writes the event into an `outbox` table **in the same
database transaction** as the business change. Either both commit or neither does. A separate
**relay** then reads unpublished rows and sends them to Kafka:

1. `SELECT ... FROM outbox WHERE published_at IS NULL ORDER BY created_at LIMIT 100 FOR UPDATE SKIP LOCKED`
2. send every row to Kafka (`acks=all`, idempotent producer) and wait for all acknowledgements
3. `UPDATE outbox SET published_at = now WHERE id IN (...)`, then commit

The relay runs every 500 ms under a **ShedLock** lock, so only one instance relays at a time,
and events of one user leave in commit order (Kafka then keeps per-key order).

Delivery is **at least once**: if the relay crashes after Kafka acknowledged but before the
commit, the rows are sent again. Every message carries its `eventId` (the outbox row id), and
every consumer stores processed ids in `processed_events` in the same transaction as its effect,
so a duplicate has no effect (effectively once).

## Alternatives considered
- **Change data capture (Debezium reading the Postgres WAL).** No polling and lower latency,
  and the outbox table can stay empty. But it is another distributed system to run (Kafka
  Connect, replication slots that can fill the disk if the connector stops). Worth it at a
  larger scale; polling is enough for ~100 events/s.
- **Kafka transactions / XA two-phase commit.** Kafka transactions cover Kafka only, not
  Postgres. XA across Postgres and Kafka is not supported by Kafka and is fragile where it
  exists.
- **Spring Modulith's event publication registry.** A good fit inside banking-core (M2),
  and it implements the same idea. identity-service uses a hand-written outbox to show the
  mechanism explicitly.

## Consequences
- ✅ No lost events and no phantom events, whatever crashes when.
- ✅ The relay can be down for minutes: events queue up in the table and leave later.
- ⚠️ Up to ~0.5 s extra latency (poll interval).
- ⚠️ Duplicates are possible by design: consumers must be idempotent (enforced by the rule in
  `CLAUDE.md`).
- ⚠️ The outbox table grows: published rows are deleted after 7 days by a scheduled job.
