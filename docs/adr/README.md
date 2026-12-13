# Architecture Decision Records

An ADR records one decision that has trade-offs: the context, the decision, the alternatives
that were rejected and why, and the consequences we accept. New ADRs get the next number.
A decision that changes later gets a new ADR that supersedes the old one; old ADRs are never
rewritten.

| # | Decision | Status |
|---|---|---|
| [001](001-split-services-by-consistency-boundary.md) | Split services by consistency boundary (modular-monolith core + identity + notification) | Accepted |
| [002](002-postgresql-instead-of-mongodb.md) | PostgreSQL instead of MongoDB | Accepted |
| [003](003-gradle-multi-project-build.md) | One Gradle multi-project build with convention plugins | Accepted |
| [004](004-transactional-outbox-with-polling-relay.md) | Transactional outbox with a polling relay (at-least-once, idempotent consumers) | Accepted |
| [005](005-rs256-access-tokens-and-jwks.md) | RS256 access tokens verified locally with JWKS | Accepted |
| [006](006-refresh-token-rotation-in-httponly-cookie.md) | Rotating refresh tokens in an HttpOnly cookie, access token in memory | Accepted |
| [007](007-plain-sql-with-jdbcclient-in-identity.md) | Plain SQL with JdbcClient in identity-service (no JPA) | Accepted |
