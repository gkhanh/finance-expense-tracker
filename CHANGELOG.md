# Changelog

All notable changes per release. Format based on [Keep a Changelog](https://keepachangelog.com/),
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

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
