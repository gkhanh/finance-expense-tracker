# ADR-001: Split services by consistency boundary

- **Status:** Accepted (2026-12-13)
- **Deciders:** owner, with Claude as reviewer

## Context
Finance Tracker must serve thousands of concurrent users, grow later, and look like something a team at
a large company would build. There are three common shapes:

1. **One monolith**: one deployable, one database.
2. **Microservice per noun**: wallet, ledger, transfer, payout, and so on, each with its own
   database, talking through Kafka (the original marketplace PLAN.md).
3. **Split by consistency boundary**: keep together what must change atomically; separate what
   can be eventually consistent.

The deciding requirement is money correctness. A P2P transfer must debit one wallet, credit
another and write the journal entry **atomically**. Either all three happen or none does.

## Decision
Use option 3:

| Deployable | Contains | Why it is separate (or not) |
|---|---|---|
| `banking-core` | account, ledger, transfer, deposit, withdrawal, recon, admin modules | Everything that must be atomic with money, inside **one Postgres transaction**. A modular monolith: Spring Modulith enforces module boundaries, each module owns its tables, and a test fails if a module uses another's internals. |
| `identity-service` | users, passwords, 2FA, Google login, token issuing | Security boundary (credentials live apart from money). Different load profile: bcrypt makes login CPU-heavy, and a login storm must not starve transfers. Industry-standard split (Cognito, Auth0, Keycloak). |
| `notification-service` | email and in-app notifications | Failure isolation: if the mail provider is down, money must still move. Eventually consistent via Kafka. |
| `bank-simulator` | fake partner bank | Plays an external system we do not control, with timeouts, failures and duplicate webhooks. |

Services talk asynchronously through Kafka (transactional outbox on the producer, idempotent
consumers). Other services verify JWTs locally with identity's public key (JWKS), so identity
is not called on every request.

## Alternatives considered
- **Microservice per noun.** Rejected. A transfer would span the wallet and ledger services, so
  it would need a saga: a sequence of local transactions with compensating actions when a later
  step fails. Every transfer would pass through states where money has left Alice but not yet
  reached Bob, and the ledger would only be *eventually* consistent with balances. "Can I spend
  this money right now?" must be answered from a consistent state, so this adds risk and
  complexity without a scaling benefit at our load (100 transfers/s at 10× headroom is easy for
  one Postgres).
- **Pure monolith.** Simpler, but it mixes credential storage with money, lets a login storm or
  an email outage hurt transfers, and teaches nothing about event-driven integration. Rejected,
  narrowly: at this load it would work, and that is a fair interview point.
- **Keycloak instead of our own identity-service.** A valid "buy" option, and the right choice
  for many real companies. Rejected here because the existing auth code (TOTP, email OTP, Google)
  can be reused and hardened, which teaches JWT signing, JWKS, refresh-token rotation and
  brute-force protection first-hand.
- **Spring Cloud Gateway.** Not needed. Nginx (locally and on EC2) and an AWS ALB (scale test)
  already do TLS termination, path routing and rate limiting without another JVM.

## Consequences
- ✅ Transfers are simple, strongly consistent SQL transactions, which makes them easy to test
  and reason about.
- ✅ Modules inside banking-core can be extracted later if one needs independent scaling or its
  own team; Modulith's verification keeps that option open.
- ✅ Real event-driven patterns (outbox, idempotent consumers, DLQ) are still exercised, at the
  boundaries where eventual consistency is acceptable.
- ⚠️ banking-core's database is the scaling bottleneck. The documented path: read replicas for
  history, partitioning `postings` by month, then sharding by customer (cross-shard transfers
  would then need a saga, which is the trade-off we postponed on purpose).
- ⚠️ Kafka and four deployables cost memory on a small EC2 (see M5 sizing).
- ⚠️ Shared event classes (`libs/common-events`) couple producers and consumers at build time.
  Accepted for now; a schema registry is the next step if teams split.
  *(Later: this library was never built; each service has its own event classes.)*

## How to explain it in one breath
"I split along consistency and failure boundaries, not along nouns. Everything that must be
atomic with money is one modular monolith on one Postgres, so a transfer is one ACID
transaction. Identity and notifications are separate because they have different security,
load and failure profiles, and they integrate through Kafka with an outbox and idempotent
consumers."
