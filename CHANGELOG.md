# Changelog

All notable changes per release. Format based on [Keep a Changelog](https://keepachangelog.com/),
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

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
