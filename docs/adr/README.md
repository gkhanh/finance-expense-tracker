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
| [008](008-double-entry-ledger-with-cached-wallet-balances.md) | Double-entry ledger; cached wallet balances, uncached system accounts (hot account) | Accepted |
| [009](009-pessimistic-wallet-locks-in-id-order.md) | Pessimistic wallet locks taken in ascending id order | Accepted |
| [010](010-idempotency-keys-stored-with-the-effect.md) | Idempotency keys stored in the same transaction as the effect | Accepted |
| [011](011-modulith-modules-and-local-customer-projection.md) | Spring Modulith modules in banking-core, local customer projection | Accepted |
| [012](012-signed-bank-webhooks-with-an-inbox.md) | Signed bank webhooks (HMAC + timestamp), deduplicated by an inbox in the same transaction | Accepted |
| [013](013-withdrawal-state-machine-and-payout-dispatcher.md) | Withdrawals as a state machine; claim-then-call dispatcher, payout key = withdrawal id | Accepted |
| [014](014-email-outbox-in-a-separate-service.md) | Notifications in their own service, with an email outbox | Accepted |
| [015](015-daily-reconciliation-reports-never-corrects.md) | Daily reconciliation over a moving window; it reports and never corrects | Accepted |
| [016](016-account-closure-as-a-choreographed-saga.md) | Account closure as a saga without compensation; usernames are retired | Accepted |
| [017](017-one-server-deployed-through-ssm.md) | One server with Docker Compose, deployed by commit through SSM | Accepted |
| [018](018-nightly-dumps-and-a-restore-drill.md) | Nightly logical dumps, proven by a restore drill | Accepted |
| [019](019-separate-owner-for-the-ledger-tables.md) | A separate owner for the ledger tables; the application may not change history | Accepted |
| [020](020-refuse-work-at-the-edge-when-busy.md) | A cap on requests in progress and a limit per session, in Nginx | Accepted |
| [021](021-expense-records-are-not-ledger-entries.md) | Expenses and revenues in their own tables and modules, apart from the ledger | Accepted |
| [022](022-ship-images-over-ssh-to-a-demo-server.md) | The demo server gets images over SSH, built on your computer | Accepted |
