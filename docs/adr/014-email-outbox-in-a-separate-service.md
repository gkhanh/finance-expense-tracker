# ADR-014: Notifications in their own service, with an email outbox

- **Status:** Accepted (2026-12-15)

## Context
Customers must hear about every money event. Email goes through SMTP, a slow system that fails
for minutes or hours, and that cannot say "I already have this message". A transfer must not
wait for it, and a mail outage must not lose a message.

## Decision
1. **notification-service** consumes `identity.events` and `banking.events` and owns its database.
   Nothing in the money path calls it.
2. **Consuming an event only writes rows**: `processed_events`, the feed entry and an `emails` row
   with status `PENDING`, in one transaction. No SMTP call happens there.
3. **A job sends the pending emails**: claim with `FOR UPDATE SKIP LOCKED`, commit, send, mark
   `SENT`. Errors retry with backoff; after 8 attempts the row is `FAILED`.
4. **Each consumer group has its own dead-letter topic** (`banking.events.notification.dlq`).

## Alternatives considered
- **Send inside the Kafka listener.** One table less. But a slow mail server then blocks the
  partition, and a rollback after the SMTP call sends the email again on every retry.
- **A module inside banking-core.** No network, no projection of addresses. But email load and
  mail outages would share the process that moves money, which is what ADR-001 avoids.
- **A provider API (SES, SendGrid).** Better delivery, some accept an idempotency key. It changes
  step 3 only, so it can come later.

## Consequences
- ✅ With the mail server down, transfers work, the feed fills, and the emails go out afterwards.
- ⚠️ Email is **at least once**: a crash between "accepted by SMTP" and "marked SENT" sends it
  twice. SMTP offers no way around that; a rare duplicate beats a lost message.
- ⚠️ The address is a copy. An event may arrive before its `UserRegistered` (other topic, no
  order between topics), so the email waits until the address is known.
