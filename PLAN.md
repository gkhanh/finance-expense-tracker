# Finance Tracker: Build Plan

## 1. Goal
**The core: a finance tracker.** Users write down what they spend and what they earn, and see
their balance, trends and where the money goes. This is what the app has been since v1 and what comes
first. The first rebuild (M0 to M6) left it out; M7 brought it back.

**The expansion: a wallet** with a production-style backend in the style of PayPal or Revolut, to learn
system design and fintech engineering. Customers hold a
wallet in VND, deposit money by bank transfer to a personal virtual account number, send money
to other customers instantly, and withdraw to their own bank account. Every money movement is
recorded in a double-entry ledger. A daily job reconciles the ledger with the partner bank's
statement. The system runs in Docker on AWS EC2 and is designed to serve thousands of concurrent
users.

The app grew out of the "Finance & Expense Tracker" (tag `v1-expense-tracker`). Its auth code
(JWT, Google login, TOTP 2FA, email OTP) becomes `identity-service`; its Angular app becomes `web/`.

## 2. Load targets (design inputs)
| Metric | Value |
|---|---|
| Registered users | 50,000 |
| Daily active users | 10,000 |
| Concurrent users at peak | 2,000 |
| Reads at peak, 10x headroom | ~1,000 req/s |
| Transfers at peak, 10x headroom | ~100 tx/s |

Conclusion: one Postgres and a few stateless JVMs handle this easily. The hard part is
**correctness under failure**: no double spend, no double payout, no lost event, no duplicated
ledger entry, and balances that always reconcile. Scale comes from stateless services that scale
horizontally, Kafka partitioning, indexes and keyset pagination; not from exotic infrastructure.

## 3. Business rules
- Money: VND, integer `long` minor units (VND has no minor unit, so 1 = 1 ₫). Never `double`.
- No overdraft: a customer balance can never go below 0.
- P2P transfer: minimum 1,000 ₫, maximum 50,000,000 ₫ per transfer, daily outgoing limit
  100,000,000 ₫ (all configurable). Instant and final.
- Deposit: the customer sends a bank transfer to their virtual account number at the partner
  bank. The bank notifies us by webhook and the wallet is credited.
- Withdrawal: minimum 10,000 ₫, to a bank account number typed each time. The money is
  reserved immediately and settles asynchronously. If the bank rejects it, the money returns to
  the wallet through a reversing entry.
- Step-up 2FA: required for withdrawals and transfers of 10,000,000 ₫ or more, when the last
  second factor is older than 5 minutes.
- Account closure: only when the balance is 0. Personal data is anonymised; ledger history is
  kept (record-keeping rules beat the right to erasure for financial records).
- Reconciliation: daily, compare the partner bank statement with the `bank_settlement` ledger
  account. Every mismatch creates a reconciliation issue for the FINANCE role.
- No fees in this version (the ledger supports multi-leg entries, so fees are an easy extension).

## 4. Architecture
Split by **consistency boundary**, not by noun (ADR-001).

```
 Browser (Angular) ──HTTPS──► Nginx edge (routing, rate limit)   [TLS: Caddy; scale test: AWS ALB]
                                 │ /api/auth/*, /api/users/*   │ /api/*
                                 ▼                              ▼
                        identity-service                 banking-core (modular monolith)
                        users, 2FA, Google login,        account · ledger · transfer ·
                        JWT (RS256) + JWKS               deposit · withdrawal · recon · admin
                           │ outbox                         │ outbox        ▲ │ HTTP + signed webhooks
                           ▼                                ▼               │ ▼
                     ──────────── Kafka (identity.events, banking.events, *.dlq) ────────────
                                         │                       bank-simulator (fake partner bank)
                                         ▼
                                 notification-service (email, in-app feed)
  Postgres 16: one database per service · Redis: rate limits and OTP attempt counters
```

- **banking-core** holds everything that must be atomic with money: one Postgres transaction
  debits, credits and writes the journal entry. Spring Modulith splits it into modules that own
  their own tables; a test fails if a module touches another module's internals, so any module
  can later be extracted into its own service.
- **identity-service** is a separate security boundary. Login is CPU-heavy (bcrypt) and must not
  starve transfers. Other services verify JWTs locally with the public key from JWKS.
- **notification-service** is separate to isolate failure: an email outage never blocks money.
- **bank-simulator** plays the external partner bank, including its failure modes.
- Each service owns its database. No service reads another service's tables.

### Kafka topics
| Topic | Producer | Consumers | Key |
|---|---|---|---|
| `identity.events` (UserRegistered, UserClosed) | identity | core, notification | userId |
| `banking.events` (TransferCompleted, DepositReceived, WithdrawalRequested, WithdrawalCompleted, WithdrawalFailed, AccountClosed) | core | notification, identity (AccountClosed) | userId of the affected customer |
| `*.dlq` | any consumer | ops | original key |

6 partitions per topic. Keying by userId keeps one customer's events in order.

### Reliability patterns (mandatory)
- **Idempotency keys** on all write APIs (`Idempotency-Key` header, stored with the response in
  the same transaction as the effect).
- **Idempotency key on every bank call**; bank webhooks verified by HMAC signature, deduplicated
  by event id, and safe when delivered out of order.
- **Transactional outbox** in every producing service; a relay publishes outbox rows to Kafka.
- **Idempotent consumers**: `processed_events(event_id PK)` written in the same transaction as the effect.
- **Retry with backoff, then DLQ** after N failures.
- **Pessimistic row locks in a fixed order** for transfers; `version` column for other updates.
- **Distributed scheduler lock** (ShedLock) for withdrawal dispatch, stuck-withdrawal checks and reconciliation.
- Ledger is **append-only**: corrections are reversing entries, never UPDATE/DELETE.

## 5. Data model (per service)
- **identity**: `users`, `oauth_identities`, `totp_secrets`, `otp_challenges`, `refresh_tokens`,
  `audit_log`, `outbox`
- **core**: `expenses`, `revenues`, `customers` (projection of identity events), `accounts(id, owner_id, type, currency,
  balance, version)`, `journal_entries(id, type, reference_id, created_at)`,
  `postings(entry_id, account_id, amount)` (invariant: the postings of an entry sum to 0),
  `transfers`, `deposits`, `beneficiaries`, `withdrawals`, `idempotency_keys`,
  `processed_events`, `processed_webhooks`, `recon_runs`, `recon_issues`, `outbox`, `shedlock`
- **notification**: `notifications`, `processed_events`
- **bank-simulator**: `virtual_accounts`, `payouts`, `statement_lines`

Ledger accounts: `customer_wallet:{userId}` (liability), `bank_settlement` (asset: our money at
the partner bank), `withdrawals_in_transit` (liability: money promised to the bank, not settled).

## 6. Tech stack
Java 25, Spring Boot 4, Gradle (multi-project, version catalog), plain SQL with JdbcClient, Flyway,
PostgreSQL 16, Kafka (KRaft), Spring Kafka, Spring Modulith, Spring Security (resource server,
RS256 JWT), Redis + Bucket4j, ShedLock, Angular 21 + Tailwind, Nginx, JUnit 5 + AssertJ + jqwik +
Testcontainers + WireMock, k6, Docker Compose, GitHub Actions, Micrometer + Prometheus + Grafana,
AWS (EC2, S3, SSM Parameter Store; ALB + Auto Scaling + RDS for the scale test), Terraform.

## 7. Repository layout
```
CLAUDE.md, PLAN.md, CHANGELOG.md
settings.gradle, build.gradle, gradle.properties, gradle/libs.versions.toml, buildSrc/
libs/            common-money
services/        identity-service, banking-core, notification-service, bank-simulator
web/             Angular app
deploy/          docker-compose*.yml, scripts/, postgres/, nginx/, caddy/, prometheus/, alertmanager/,
                 grafana/, k6/, terraform/
docs/            learning-guide.md, 01-problem.md, 02-money-flow.md, architecture.md, workflow.md,
                 test-plan.md, adr/, design/, learn/, runbooks/, interview/
.github/workflows/
```

## 8. Milestones (each ends with tests green, ADRs, `docs/learn/Mx.md`, and a tag)
Versions 0.x are development milestones; **1.0 is the first release**. A large milestone is built
in slices, one `feature/<topic>` branch each.

**M0 – Foundation (v0.1).** Gradle multi-project, docker-compose (Postgres, Kafka, Redis, Mailpit),
`common-money` with unit and property tests, CI, problem and money-flow docs, ADRs 001–003.
*Done when:* `docker compose up` starts healthy infra; `./gradlew build` and CI are green.

**M1 – identity-service (v0.2).** Rebuild auth on Postgres and fix the security bugs found in the
old app (see `docs/learn/M0.md`): RS256 JWT + JWKS, refresh-token rotation with reuse detection,
challenge-bound 2FA, hashed OTPs with attempt limits, Google token verification, DTO-only
responses, safe avatar upload, ProblemDetail errors, outbox → `identity.events`. Web app updated.
*Done when:* every old bug has a regression test; refresh reuse detection and lockout are tested.

**M2 – Accounts, ledger and P2P transfers (v0.3).** `UserRegistered` → wallet + customer
projection; double-entry ledger; `POST /api/transfers` with idempotency and limits; balance and
keyset-paginated history. Web: dashboard, send money, history.
*Done when:* 1,000 concurrent random transfers keep total money constant, never go negative,
never deadlock, and every cached balance equals its ledger sum; duplicates have no effect.

**M3 – Deposits and withdrawals (v0.4).** bank-simulator with chaos settings; deposit webhook;
withdrawal state machine `REQUESTED → SENT → COMPLETED | FAILED` with dispatcher, retries, reversing
entries, stuck-withdrawal job and step-up 2FA.
*Done when:* timeout-after-success gives no double payout; duplicate and out-of-order webhooks
are harmless; a failed withdrawal returns the funds and the ledger explains it line by line.

**M4 – Notifications, reconciliation, back office (v0.5).** Slices:
1. `notifications`: notification-service (email + in-app feed, DLQ).
2. `notifications-web`: feed page and unread count.
3. `transfer-step-up`: step-up 2FA for large transfers (section 3; missed in M3).
4. `reconciliation`: daily comparison of the bank statement with the ledger.
5. `back-office`: admin screens for recon issues, stuck withdrawals, account freeze and audit log.
6. `account-closure`: close an account at balance 0 and anonymise the user (moved from M1 and M2).

*Done when:* a money event shows up in the feed and by email, and still does after a mail outage;
a large transfer without a recent second factor is refused; an injected mismatch is detected and
shown in the admin UI; a frozen account cannot send money; an account with money cannot be closed.

**M5 – Hardening and EC2 deployment (v0.6).** Slices:
1. `observability`: Prometheus, Grafana, trace ids across HTTP and Kafka.
2. `deploy`: production images, CI deploy to EC2 with health gate and rollback, HTTPS, SSM secrets.
3. `backups`: S3 avatars and backups, restore runbook.
4. `hardening`: edge rate limits, separate database migration role, webhook secret rotation.

*Done when:* the public HTTPS URL works end to end, main deploys automatically, restore drill documented.

**M6 – Scale test and interview pack (v1.0).** k6 at 2,000 virtual users (p95 < 300 ms on writes)
against a temporary Terraform stack (ALB, Auto Scaling group, RDS), tuning, `scaling.md`, and the
interview pack in `docs/interview/`.

**M7 – Expense tracking, the core (part of 1.0).** Expenses, revenues and reports return from v1 on the new foundation,
with the same screens; the wallet becomes a section of its own.
*Done when:* records can be added, changed and deleted only by their owner, a double click adds one, and the
overview adds up to the đồng.

## 9. Definition of done (every milestone)
- Unit + integration tests (Testcontainers) green locally and in CI.
- No money arithmetic outside `Money`.
- An ADR for every non-obvious decision.
- `docs/learn/Mx.md` written; `CHANGELOG.md` updated; `dev` merged to `main` and tagged.
