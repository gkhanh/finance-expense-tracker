# ADR-010: Idempotency keys stored in the same transaction as the effect

- **Status:** Accepted (2026-12-14)

## Context
A phone sends a transfer, and the response is lost: tunnel, timeout, app killed. The client
cannot know whether the money moved. If it does not retry, a transfer may be missing; if it
retries blindly, the money may move twice. Double clicks and proxy retries cause the same
problem. Every write API that moves money must be safe to retry.

## Decision
Every write API requires an `Idempotency-Key` header (8–64 characters `[A-Za-z0-9_-]`). The
client creates a new key per operation it means to perform, and sends the same key when it
retries that operation.

`IdempotentRequests.execute()` runs the operation in one transaction:

1. `INSERT INTO idempotency_keys (user_id, idem_key, request_hash) ON CONFLICT DO NOTHING`.
   The request hash is SHA-256 of the operation name plus the JSON body.
2. Inserted → run the operation, store its response status and body on the key row, commit.
   **The key and the effect commit together or not at all.**
3. Not inserted → the key was used before:
   - same hash → return the stored response, with the header `Idempotent-Replayed: true`;
   - different hash → 422 `idempotency_key_reused` (a client bug, or an attack).
4. A parallel request with the same key waits on the primary key until the first one ends.
   If the first committed, the second replays its response; if it rolled back, the second
   runs.
5. Errors roll back the key too. A refused request (insufficient funds, over a limit) had no
   effect, so its retry is evaluated again: after a top-up, the same retry can succeed.

Keys are scoped per user (the primary key is `(user_id, idem_key)`) and deleted after 7 days.

## Alternatives considered
- **Store the key in Redis, separately from the effect.** Fast, but there is no transaction
  across Redis and Postgres: a crash between the two leaves "key saved, transfer lost" or the
  reverse, which is exactly the bug the key must prevent.
- **Deduplicate on a business field (amount + recipient within N seconds).** Blocks two real,
  identical transfers (two coffees), and still lets through a retry that arrives after N
  seconds.
- **Store failed responses too** (as Stripe does). A retry would then return the old "not
  enough money" even after a top-up. Storing only successes makes retries more useful and is
  still safe, because a failure had no effect.

## Consequences
- ✅ Retries are always safe: `IdempotencyIntegrationTest` sends 8 parallel requests with one
  key and the money moves once.
- ✅ The web app keeps one key per transfer the user means to make. A new key is created when
  the form changes or after a success.
- ⚠️ One extra row and index lookup per write (insert, then update).
- ⚠️ A key is valid for 7 days; a retry after that is treated as a new request.
