# ADR-011: Spring Modulith modules in banking-core, with a local customer projection

- **Status:** Accepted (2026-12-14)

## Context
ADR-001 puts everything that must be atomic with money in one service, banking-core. That
service will hold the ledger, customers, transfers, deposits, withdrawals, reconciliation and
the back office. Without boundaries it becomes a "big ball of mud": any class can call any
other and join any table, and nothing can be extracted later.

A transfer also needs the recipient by username. Usernames belong to identity-service.

## Decision
- **One Spring Modulith module per business capability**: `ledger`, `customer`, `transfer`,
  `sandbox`, plus an open `shared` module (errors, security, idempotency, outbox, messaging).
  Other modules may use only a module's top-level package (its API); sub-packages such as
  `internal` and `web` are private.
- **`ModulithStructureTest`** runs `ApplicationModules.verify()` and fails the build on a
  dependency cycle or on access to another module's internals. It also writes PlantUML
  diagrams of the modules.
- **Each module owns its tables**, with no SQL joins or foreign keys across modules. Modules
  call each other's Java APIs inside one transaction: atomic, without a saga.
- **banking-core never calls identity-service.** It keeps its own `customers` table, a
  *projection* built from `UserRegistered` events on Kafka. Recipient lookup and transfers read
  it locally, so identity being slow or down cannot block a transfer.
- **Tolerant reader**: the consumer reads only the fields it needs and skips unknown event
  types, so identity can add fields and events without breaking banking-core.

## Alternatives considered
- **Plain packages, no verification.** Same layout, but the boundaries hold only as long as
  everyone remembers them. The verification test makes them a build failure.
- **Separate microservices for ledger, transfer and customer.** A transfer would become a
  distributed saga with compensations, and balances only eventually consistent (ADR-001).
- **Synchronous call to identity on every transfer** (`GET /users?username=`). Simpler at
  first, but it couples availability (identity down means no transfers) and adds a network
  hop to the hot path.
- **Gradle subprojects per module.** Stronger compile-time walls, but much more build
  configuration. Modulith gives the same rule with one test.

## Consequences
- ✅ A module can be extracted into its own service later: its tables and its API are already
  separate.
- ✅ Transfers do not depend on identity-service being up.
- ⚠️ The projection is eventually consistent: for a moment after sign-up the wallet does not
  exist yet (409 `account_not_ready`, and the web app says "being set up").
- ⚠️ Username changes would need a `UsernameChanged` event (not supported yet; usernames are
  fixed).
