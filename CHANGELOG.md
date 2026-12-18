# Changelog

All notable changes per release. Format based on [Keep a Changelog](https://keepachangelog.com/),
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased] – M7 expense tracking, the core of the app
Part of 1.0.0.
### Added
- Expenses and revenues, and an overview with net balance, monthly totals, six-month trend and
  categories: the core of v1, which the rebuild had left out. Amounts are exact, and only the owner can
  reach a record (ADR-021).

### Changed
- The menu starts with Overview, Expenses and Revenues. The former dashboard is the Wallet page, in a section
  with Send money, Add money, Withdraw and History.
- Closing an account also deletes its expenses and revenues.

## [Unreleased] – M6 load test, scaling, interview pack
Becomes 1.0.0 together with M5, when both have run on AWS.
### Added
- Load test with k6 against a separate copy of the stack (`deploy/scripts/load-test.sh`): 2,000
  customers, 1,100 requests a second, no errors, 95% of transfers under 10 ms on one computer.
- Overlay for several machines (`docker-compose.scale.yml`) and a Terraform stack with load balancer,
  Auto Scaling and RDS for one afternoon (never applied yet).
- Learning guide, interview pack, scaling notes; `deploy/scripts/chaos.sh` for the failure drills.
- Settings for a server with 1 GB of memory (`docker-compose.small.yml`).
- Attack test on a pretend 1 GB server (`deploy/scripts/small-server.sh`).
- The demo on one small EC2 server from your computer (`deploy/scripts/server.sh`): images built
  for the server's processor and sent over SSH, a free sslip.io name (ADR-022).
- Nginx caps the requests in progress per service (503 `server_busy`) and limits each session to 5
  requests a second (ADR-020).

### Fixed
- 502 from about 470 requests a second: Nginx now reuses its connections to the services.
- Many addresses together could crash banking-core by filling its memory, although each one stayed
  under the limit per address.
- Emails were limited to 25 a second by the sending job; now limited by the mail server.
- The first `docker compose up --build` on a new machine could fail: the service images now take turns
  on the shared Gradle cache.

## [Unreleased] – M5 observability, deployment, backups, hardening
Becomes 0.6.0 when the deployment has run in a real AWS account.
### Added
- One request id from the browser to the logs of every service, through the outbox and Kafka.
- Prometheus metrics in all services, eight alerts with tests, Alertmanager, a Grafana dashboard
  (Compose profile `monitoring`).
- Deployment by commit with health gate and automatic rollback (`deploy/scripts/deploy.sh`), production
  overlay with Caddy for HTTPS, GitHub workflow through OIDC and SSM, Terraform for one EC2 server.
- Avatars in S3 when `AVATAR_S3_BUCKET` is set.
- Nightly backups with checksums, `restore.sh`, a restore drill that checks the ledger.
- Request limits per address in Nginx: 20 a second, 5 for sign-in, with bursts.
- A second accepted webhook secret during a rotation (`BANK_WEBHOOK_SECRET_PREVIOUS`).
- Runbooks; ADR-017 to ADR-019; M5 learning notes.

### Changed
- The tables of `core` belong to `core_owner`; the application can no longer change or delete ledger
  entries. **Run `deploy/scripts/generate-dev-secrets.sh` once**: it adds `CORE_DB_OWNER_PASSWORD`.
  Existing databases are moved at the next start.

## [0.5.0] – 2026-12-15 – M4 notifications, reconciliation, back office, account closure
### Added
- notification-service (port 8084, Postgres `notification`): in-app feed and emails from
  `banking.events`, email outbox with retries, its own dead-letter topics;
  `GET /api/notifications`, `PUT /api/notifications/{id}/read`, `PUT /api/notifications/read-all`.
- Step-up 2FA for transfers from 10,000,000 ₫, the same rule as withdrawals
  (`banking.step-up`).
- Reconciliation: nightly one-to-one comparison of the bank statement with `BANK_SETTLEMENT`,
  issues `MISSING_IN_LEDGER`, `MISSING_AT_BANK`, `AMOUNT_MISMATCH`, `UNMATCHED_DEPOSIT`.
- Back office for FINANCE and ADMIN: issues, payouts that need attention, customers (freeze and
  unfreeze), append-only log of staff actions, identity's security events;
  `deploy/scripts/set-role.sh`.
- Account closure: `POST /api/accounts/me/closure`, events `AccountClosed` and `UserClosed`,
  personal data erased in every service, usernames retired for good.
- bank-simulator: `transactionId` on statement lines, chaos setting `loseWebhooks`.
- Web: notifications page and unread count, staff screens (loaded on demand), step-up when
  sending money, "Close account" in the settings.
- Tests: identity 105, banking-core 115, notification 13, bank-simulator 10, web 57; the smoke
  test loses a webhook and finds it, freezes a customer and closes an account.
- ADR-014 to ADR-016, M4 learning notes, reading guide, comparison of v1 with today.

### Changed
- The refresh cookie is named `ft_refresh`. Everyone has to sign in once more.
- Milestones before 1.0 are tags, without release branches; branch names carry no milestone number.

### Fixed
- A bank that does not answer is 503 `bank_unavailable` instead of 500.

## [0.4.0] – 2026-12-14 – M3 deposits and withdrawals through the bank
### Added
- bank-simulator (port 8083, Postgres `banksim`): virtual accounts, simulated incoming
  transfers, payouts with idempotency keys (422 on a reused key), asynchronous settling, a
  statement API, HMAC-signed webhooks retried with backoff, and runtime chaos (failure rate,
  settle delay, response delay after commit, duplicate and shuffled webhooks).
- banking-core `bank` module: bank client (ACCEPTED / REJECTED / UNKNOWN) and
  `POST /webhooks/bank` with signature and timestamp checks and an inbox table.
- Deposits: an account number per customer (`GET /api/deposits/account`), `deposit.received`
  → `DEPOSIT` entry and `DepositReceived` event; unknown accounts kept as UNMATCHED;
  sandbox `POST /api/sandbox/bank-transfer`.
- Withdrawals: `POST /api/withdrawals` (Idempotency-Key, 10,000–50,000,000 ₫), money reserved
  in transit, payout dispatcher (claim then call, key = withdrawal id, backoff), webhook
  handling with conditional updates, reversal on failure, stuck-withdrawal job, events
  `WithdrawalRequested` / `WithdrawalCompleted` / `WithdrawalFailed`;
  `GET /api/withdrawals[/{id}]`.
- identity: step-up `POST /api/users/me/step-up` (TOTP, replay-protected, 5 per 15 min) →
  access token with a fresh `mfa_at`; withdrawals from 10,000,000 ₫ need it.
- Web: Add money and Withdraw pages (step-up flow, recent withdrawals).
- Compose service for the simulator, `BANK_API_KEY` / `BANK_WEBHOOK_SECRET` in the secrets
  script; smoke test covers deposit, completed and failed withdrawal, step-up.
- Tests: bank-simulator 9, identity 99, banking-core 82, web 38.
- ADR-012, ADR-013, M3 learning notes.

### Fixed
- Nginx answered 502 after a service container was recreated (it kept the old IP); it now
  re-resolves service names through Docker's DNS.
- The web app no longer refreshes the session on a 401 that is an answer about the request
  (a wrong step-up code).

## [0.3.0] – 2026-12-14 – M2 banking-core: ledger and P2P transfers
### Added
- banking-core (Spring Boot 4 + Spring Modulith, Postgres `core`): modules `ledger`,
  `customer`, `transfer`, `sandbox` and an open `shared` module; `ModulithStructureTest`.
- Double-entry ledger: append-only entries and postings (triggers), a deferred trigger that
  checks every entry sums to zero at commit, cached wallet balances with `CHECK (balance >= 0)`,
  running balances, uncached system accounts.
- Wallet opened from `UserRegistered` (idempotent consumer, tolerant reader, retry with
  backoff, DLQ); local customer projection and exact-username lookup.
- P2P transfers: `POST /api/transfers` with `Idempotency-Key`, wallet locks in id order,
  per-transfer and daily limits (Vietnam calendar day), `TransferCompleted` through the
  outbox to `banking.events`; `GET /api/transfers/{id}` for the two parties only.
- `GET /api/accounts/me`, `GET /api/transactions` (keyset cursor), `GET /api/transactions/{id}`.
- Sandbox top-up for demo money (`SANDBOX_ENABLED`, on locally, off by default).
- banking-core image and Compose service; Nginx routes non-identity `/api` to banking-core.
- Web: balance and recent activity, demo top-up, Send money (one idempotency key per
  transfer), History with "Load more".
- Tests: 55 banking-core tests, including 1,000 concurrent transfers that keep every
  ledger invariant; 31 web tests; the smoke test covers wallet, top-up, transfer and replay.
- ADR-008 to ADR-011, M2 learning notes.

### Fixed
- The sidebar logo still read "NEO BANK" after the rename was reverted.

## [0.2.0] – 2026-12-13 – M1 identity-service
### Added
- identity-service rebuilt on PostgreSQL (Flyway, plain SQL with `JdbcClient`): registration,
  password login, challenge-based 2FA (TOTP with replay protection, or an emailed code),
  password reset, Google sign-in, avatars, public auth config.
- RS256 access tokens (15 min) and `/.well-known/jwks.json`; rotating refresh tokens in an
  HttpOnly `SameSite=Strict` cookie with reuse detection that revokes the token family.
- Redis rate limits (fail open) for login, registration, OTP sending and password reset.
- Transactional outbox and a ShedLock-guarded relay publishing `UserRegistered` to
  `identity.events`.
- Audit log, RFC 9457 problem responses with a `code`, correlation ids.
- Layered, non-root container image; Compose `app` profile with identity-service and the
  Nginx edge (`web`); `deploy/scripts/generate-dev-secrets.sh`.
- Web: challenge sign-in, TOTP enrolment, emailed codes, password reset, avatar settings,
  access token in memory with silent refresh.
- Tests: 94 identity tests (unit + Testcontainers), 23 web tests, an end-to-end smoke test
  through Nginx run in CI on the full stack.
- ADR-004 to ADR-007, M1 design and learning notes.

### Fixed
- Bugs 1–6 and 8 from the audit in `docs/learn/M0.md`: secrets leaked in API responses,
  client-chosen roles, account takeover through `/verify-2fa-oauth`, brute-forceable reset
  codes and user enumeration, unchecked Google token audience, stored XSS through avatars,
  500s with internal messages, unrevocable 24-hour tokens.
- The TOTP secret is no longer sent to a third-party QR code service.

### Removed
- MongoDB, the expense/revenue screens and the `google-api-client` dependency.

## [0.1.0] – 2026-12-13 – M0 Foundation
### Added
- Banking plan (`PLAN.md`), agent rules (`CLAUDE.md`) and the git workflow skill.
- Gradle multi-project build with a version catalog and convention plugins; Spring Boot 4.2.0,
  Java 25, Gradle 9.9.4 (wrapper verified by SHA-256).
- `libs/common-money`: `Money` value object in `long` minor units, with 33 example and
  property-based tests.
- `deploy/docker-compose.yml`: Postgres 16 (one database and role per service), Kafka 4.3
  (KRaft, explicit topics), Redis 8.6, Mailpit.
- GitHub Actions CI: backend build and tests, web build and tests, infrastructure health check.
- Docs: problem statement, money flow and ledger entries, ADR-001 to ADR-003, M0 design and
  learning notes.

### Changed
- The expense-tracker backend moved to `services/identity-service` (rebuilt in M1) and the
  Angular app to `web/`. The previous app is preserved at tag `v1-expense-tracker`.
- Line endings normalized to LF.

### Fixed
- Three web unit tests that had never passed (stale scaffold specs).

### Removed
- The MongoDB-based root `docker-compose.yml` (replaced by `deploy/docker-compose.yml`).
