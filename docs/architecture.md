# Architecture — Finance Tracker

The current state of the system. Why it is shaped this way: [ADR-001](adr/001-split-services-by-consistency-boundary.md).
What comes next: [PLAN.md](../PLAN.md). How money moves: [02-money-flow.md](02-money-flow.md).

## 1. Context

```mermaid
flowchart LR
  customer[Customer, browser] -->|HTTPS| edge[Caddy, production only,<br/>then Nginx]
  edge --> system[Finance Tracker services]
  system -->|payouts, statements| bank[Partner bank<br/>bank-simulator]
  bank -->|signed webhooks| system
  system -->|email| smtp[SMTP: Mailpit locally]
  customer -->|Google sign-in| google[Google]
```

## 2. Components

| Component | Responsibility | Tech | Owns data | Publishes | Consumes | Status |
|---|---|---|---|---|---|---|
| `web` + Nginx | Angular app; the only public entry; routes `/api/(auth\|users\|avatars)` and `/api/admin/audit-log` to identity, `/api/notifications` to notification-service, other `/api` to banking-core | Angular 21, Nginx 1.30 | – | – | – | M1 |
| `identity-service` | Users, passwords, 2FA, Google sign-in, sessions, RS256 tokens + JWKS, avatars | Spring Boot 4, Postgres `identity`, Redis | users, challenges, refresh tokens, audit log | `identity.events` | `banking.events` (`AccountClosed`) | M1 |
| `banking-core` | Expenses, revenues and reports (the core of the app); wallets, double-entry ledger, P2P transfers, deposits and withdrawals through the bank, daily reconciliation, back office, account closure | Spring Boot 4 + Spring Modulith, Postgres `core` | expenses, revenues, accounts, journal entries, postings, transfers, withdrawals, recon issues, admin actions | `banking.events` | `identity.events` | M2 |
| `notification-service` | Emails and in-app feed from banking events | Spring Boot 4, Postgres `notification` | recipients, notifications, emails | – | `banking.events`, `identity.events` | M4 |
| `bank-simulator` | Fake partner bank with configurable failures | Spring Boot 4, Postgres `banksim` | virtual accounts, payouts, statement | webhooks | payout calls | M3 |
| Kafka | Events between services, keyed by user id, 6 partitions, `*.dlq` topics | Kafka 4.3 (KRaft) | – | – | – | M0 |

Services verify access tokens locally with identity's public key (JWKS); no service calls
identity on the request path.

## 3. Code layout

```
libs/common-money          Money in long minor units (no Spring)
services/<service>/        one Gradle project, Dockerfile, Flyway migrations each
  src/main/java/com/financetracker/<service>/<feature>/
web/                       Angular app + Nginx config
deploy/                    docker compose, Postgres init, scripts (secrets, smoke test)
buildSrc/                  Gradle convention plugins (financetracker.*-conventions)
```

identity-service is organised by feature (`auth`, `mfa`, `token`, `user`, `avatar`, ...).
banking-core is a modular monolith: each top-level package is a Spring Modulith module that
owns its tables, and a test fails on cycles or access to another module's internals.

## 4. Data

One Postgres server, one database and one login role per service (a role cannot connect to
another service's database). Schema changes are Flyway migrations, never edited once applied.

| Data | Where | Written by |
|---|---|---|
| Users, credentials, 2FA, sessions | `identity` | identity-service only |
| Expenses and revenues (the user may change and delete them) | `core` | banking-core only |
| Wallets, ledger, transfers, reconciliation, staff actions | `core` | banking-core only (ledger and staff log append-only) |
| Email addresses (copy), feed, emails | `notification` | notification-service only |
| Rate-limit counters | Redis | identity-service |
| Avatars | Docker volume, or S3 if `AVATAR_S3_BUCKET` is set | identity-service |

The tables of `core` belong to `core_owner`, which only runs migrations. The application connects as
`core_app` and cannot change ledger entries or the schema ([ADR-019](adr/019-separate-owner-for-the-ledger-tables.md)).

## 5. Key flows

1. **Sign-in**: password (or Google token) → challenge id → TOTP or emailed code → 15-minute
   access token + rotating refresh cookie. Details: [docs/learn/M1.md](learn/M1.md).
2. **Registration → wallet**: identity writes the user and `UserRegistered` to its outbox in
   one transaction; the relay publishes it; banking-core consumes it idempotently and opens the
   wallet. Duplicate delivery is skipped by `processed_events`; failures retry, then go to the DLQ.
3. **P2P transfer**: idempotency key claimed → both wallets locked in id order → limits and
   balance checked → balanced journal entry → transfer row → `TransferCompleted` in the outbox,
   all in one transaction. Details: [docs/design/M2.md](design/M2.md) and [docs/learn/M2.md](learn/M2.md);
   decisions: ledger ([ADR-008](adr/008-double-entry-ledger-with-cached-wallet-balances.md)), locking
   ([ADR-009](adr/009-pessimistic-wallet-locks-in-id-order.md)), idempotency
   ([ADR-010](adr/010-idempotency-keys-stored-with-the-effect.md)), modules and the customer projection
   ([ADR-011](adr/011-modulith-modules-and-local-customer-projection.md)).
4. **Deposit**: a transfer to the customer's account number at the bank → the bank sends a
   signed `deposit.received` webhook → `POST /webhooks/bank` checks the HMAC and timestamp,
   records the event id in the inbox and posts `DEPOSIT` (settlement → wallet) in one
   transaction ([ADR-012](adr/012-signed-bank-webhooks-with-an-inbox.md)).
5. **Withdrawal**: the money is reserved into `WITHDRAWALS_IN_TRANSIT` → the dispatcher sends
   the payout with key = withdrawal id, outside any transaction → `payout.settled` moves it to
   settlement, `payout.failed` or a 4xx returns it to the wallet; every transition is a
   conditional update ([ADR-013](adr/013-withdrawal-state-machine-and-payout-dispatcher.md)).
   Amounts from 10,000,000 ₫ need a step-up token (`mfa_at` under 5 minutes old).
   Details: [docs/design/M3.md](design/M3.md) and [docs/learn/M3.md](learn/M3.md).
6. **Notification**: a banking event → feed entry and a `PENDING` email in one transaction → a
   job sends the email with retries. Nothing in the money path waits for it
   ([ADR-014](adr/014-email-outbox-in-a-separate-service.md)).
7. **Reconciliation**: every night at 02:00 the bank's statement is matched one to one with
   `BANK_SETTLEMENT` for the last two days; differences become issues in the back office. Nothing
   is corrected automatically ([ADR-015](adr/015-daily-reconciliation-reports-never-corrects.md)).
8. **Account closure**: banking-core closes the empty wallet → `AccountClosed` → identity erases
   the user → `UserClosed` → the other services erase their copy
   ([ADR-016](adr/016-account-closure-as-a-choreographed-saga.md)).

Flows 6 to 8 are explained in [docs/learn/M4.md](learn/M4.md).

Roles: `CUSTOMER` uses the banking API; `FINANCE` sees the back office and handles issues; `ADMIN`
also freezes customers and reads the logs. Staff have no wallet. Roles are set only with
`deploy/scripts/set-role.sh`.

## 6. Non-functional requirements

| Concern | Target | How it is met |
|---|---|---|
| Load | 2,000 concurrent users, ~1,000 reads/s, ~100 transfers/s | Stateless services, keyset pagination, indexes, Kafka partitions. Measured on one computer: 0 errors at the goal, about 2,000 transfers/s at most ([scaling](learn/scaling.md)) |
| Correctness | No double spend, no lost event, balances reconcile | DB constraints and triggers, row locks, idempotency keys, outbox, idempotent consumers |
| Security | OWASP basics, no account takeover | Mandatory 2FA, RS256 + JWKS, rotating refresh tokens, rate limits per account (Redis), per address and per session (Nginx), a cap on requests in progress ([ADR-020](adr/020-refuse-work-at-the-edge-when-busy.md)), CSP, no secrets in git |
| Observability | Find any request's logs; hear about problems first | One id from the request to the consumers' logs; Prometheus metrics, eight alerts by email, Grafana |
| Deployment | Go back without thinking | Images per commit, health gate, automatic rollback ([ADR-017](adr/017-one-server-deployed-through-ssm.md)) |
| Recovery | Lose at most 24 h, restore in minutes | Nightly dumps, monthly drill ([ADR-018](adr/018-nightly-dumps-and-a-restore-drill.md)) |

## 7. Known limits and next steps

- One Postgres and one Kafka broker: no high availability.
- Many payments to one wallet wait for each other (about 210 a second) and slow down everybody else.
- The bank is a simulator; a real bank needs its own API format, contract on idempotency keys,
  although rotating its webhook secret already works ([runbook](runbooks/rotate-secrets.md)).
- Differences are shown, not fixed: booking lost money still needs a developer and a new entry.
- Step-up is per transfer or withdrawal; many smaller ones are stopped only by the daily limit.
- banking-core runs its own migrations, so its process holds the password of the table owner.
- The deployment to AWS is written and rehearsed locally, but has not run in a real account. The same is true for the stack of the scale test.
- The outbox relay polls every 0.5 s; change-data-capture would remove the delay (ADR-004).
