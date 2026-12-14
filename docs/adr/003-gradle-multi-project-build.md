# ADR-003: One Gradle multi-project build

- **Status:** Accepted (2026-12-13)

## Context
The repo now holds several services and shared libraries. The expense tracker used Gradle; the
marketplace plan proposed Maven. Each service could also have its own separate build.

## Decision
Keep **Gradle**, as one **multi-project build** at the repo root:

- `settings.gradle` lists every library (`libs/*`) and service (`services/*`).
- `gradle/libs.versions.toml` (the version catalog) is the single source of truth for versions
  that the Spring Boot BOM does not manage.
- `buildSrc/` holds **convention plugins** (`financetracker.java-conventions`,
  `financetracker.library-conventions`, `financetracker.spring-service-conventions`), so each project's
  `build.gradle` contains only what is special about it.
- The Gradle wrapper is pinned to an exact version and verified by SHA-256
  (`distributionSha256Sum`), so a tampered download fails the build.

## Alternatives considered
- **Maven.** Equally valid and very common in banks. Switching would rewrite a working build
  for no functional gain.
- **Separate builds per service (polyrepo).** Matches "independent teams", but a single
  developer pays the cost (version drift, duplicated config) without the benefit. With
  convention plugins, a service can still move to its own repo later with little effort.

## Consequences
- ✅ `./gradlew build` builds and tests everything with one command, locally and in CI.
- ✅ Upgrading Spring Boot means editing one line.
- ⚠️ All services share one dependency set. Accepted while one person owns the repo.
