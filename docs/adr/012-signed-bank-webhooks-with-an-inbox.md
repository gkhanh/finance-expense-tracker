# ADR-012: Signed bank webhooks, deduplicated by an inbox in the same transaction

- **Status:** Accepted (2026-12-14)

## Context
The partner bank tells us about money events by calling us: a transfer arrived for a
customer's account number (`deposit.received`), a payout was paid or failed
(`payout.settled`, `payout.failed`). These calls move money in our ledger, so:

- anyone who can reach the endpoint could forge "Alice received 50,000,000 ₫";
- an attacker who once saw a real webhook could send it again later (replay);
- the bank delivers **at least once**: after a timeout or a 5xx it sends the same event again,
  and with its own retries and parallel senders events can arrive twice or out of order.

## Decision
`POST /webhooks/bank` (banking-core, `bank` module):

1. **Authenticity:** the bank signs every request:
   `X-Bank-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, t + "." + raw body)>`.
   We recompute the HMAC over the raw bytes and compare in constant time.
2. **Freshness:** the timestamp is part of the signed text; we refuse anything more than
   5 minutes from our clock. A captured webhook is useless after 5 minutes.
3. **Exactly-once effect:** in **one transaction** we
   `INSERT INTO bank_webhooks (event_id, ...) ON CONFLICT DO NOTHING` and, only if a row was
   inserted, run the handler (deposit or withdrawal module). A duplicate inserts nothing and is
   answered 200 at once. If the handler fails, the transaction rolls back, inbox row included,
   and we answer 500: the bank retries and the event is processed as if new.
4. **Second guards in the business tables:** `deposits.bank_transaction_id` is UNIQUE (the same
   transfer under a new event id), and withdrawal transitions are conditional updates
   (ADR-013), so out-of-order and contradicting events change nothing.
5. **Unknown types** are stored and acknowledged (tolerant reader): the bank can add events
   without breaking us.
6. The endpoint is not routed by Nginx: only the bank, inside the Docker network or VPC,
   reaches it. The signature still protects it if that ever changes.

## Alternatives considered
- **IP allow-list only.** Breaks with NAT, proxies and cloud egress changes, and says nothing
  about replays or a compromised host in the allowed range. Useful as an extra layer, not alone.
- **Mutual TLS.** Strong authentication of the bank, but it does not stop replays or duplicates,
  needs certificate management on both sides, and banks and PSPs (Stripe, Adyen) usually sign
  payloads instead. Could be added on top.
- **Deduplicate in Redis / in memory.** A crash between "marked as seen" and "ledger written"
  either loses the deposit or books it twice. The inbox row must commit with the effect, so it
  belongs in the same database transaction.
- **Process asynchronously (store, answer 200, handle later).** Faster answers, but then a
  failed handler needs our own retry and DLQ, and the bank's retry no longer helps. The
  handlers are short single-row transactions, so handling inline is simpler and fast enough.

## Consequences
- ✅ A forged, tampered or replayed webhook changes nothing (`BankWebhookIntegrationTest`).
- ✅ Duplicate delivery is harmless; a failing handler heals itself through the bank's retries.
- ⚠️ The shared secret must be rotated carefully: a rotation needs a short period where two
  secrets are accepted (not built yet; noted for M5).
- ⚠️ Clocks must be roughly in sync (NTP) for the 5-minute window.
- ⚠️ The inbox grows with every webhook; it needs a retention job once it matters (M5).
