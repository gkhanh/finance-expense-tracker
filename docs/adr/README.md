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
