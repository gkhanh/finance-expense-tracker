# Finance Tracker (repo `finance-expense-tracker`)

**The core is a finance tracker:** users write down what they spend (expenses) and earn (revenues),
and see totals, trends and categories. It comes first in the menu, the docs and every decision.
The expansion is a wallet in the style of PayPal or Revolut: P2P transfers, deposits and withdrawals
through a partner bank, a double-entry ledger, daily reconciliation. Never replace or hide the
core in favour of the expansion; ask the owner before removing any feature.
Built to learn Java, system design and fintech engineering, and to explain in interviews.

Type: microservices monorepo (modular-monolith core) · Stack: Java 25, Spring Boot 4, Gradle,
PostgreSQL + Flyway, Kafka, Redis, Angular 21, Nginx, Docker Compose, AWS EC2.
Mode: ship   <!-- implement, explaining each step: what · why · one concept -->

## Commands

```bash
export JAVA_HOME="$HOME/.jdks/temurin-25"          # Gradle needs JDK 25
deploy/scripts/generate-dev-secrets.sh            # first-time setup: deploy/.env + JWT key
./gradlew build                                   # all unit + Testcontainers tests (Docker on)
docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait   # whole app
python3 deploy/scripts/smoke-test.py              # end-to-end check through Nginx
cd web && npm ci && npx ng test --watch=false     # web tests
```

## Where things are

- Plan and milestones: `PLAN.md` · architecture now: `docs/architecture.md`
- Workflow, release, deploy: `docs/workflow.md` · tests: `docs/test-plan.md`
- Decisions: `docs/adr/` · milestone designs: `docs/design/Mx.md` · learning notes: `docs/learn/Mx.md`

## How to work here

- One milestone at a time (`PLAN.md`). Before coding it, write `docs/design/Mx.md`
  (components, tables, events, failure cases).
- After it, write `docs/learn/Mx.md`: what was built, why each choice, failure scenarios
  and their tests, 5 interview Q&A, "rebuild it yourself" steps.
- A choice with trade-offs gets an ADR in `docs/adr/NNN-title.md`.
- Git: the project skill `finance-expense-tracker-git` (branches, commit cadence, releases).
- Agents run commands and edit files here without asking: `.claude/settings.json` allows
  all tools for this repo only (deny rules still block secret files and force pushes).
  Work autonomously within this repo; the "Do not" list below still applies.

## Domain rules (must hold)

- Expenses and revenues are the user's own notes: editable, deletable, deleted with the account, never
  in the ledger or the wallet (ADR-021). The ledger rules below are about the wallet.
- Money is `long` minor units + a currency code (DB `BIGINT` + `CHAR(3)`, VND only). Never
  `double`, `float` or `BigDecimal`. Money arithmetic only through `libs/common-money` `Money`.
- The ledger is append-only (DB triggers block UPDATE/DELETE/TRUNCATE); corrections are
  reversing entries; the postings of every journal entry sum to 0 (checked at commit).
- Customer balances never go negative (`CHECK (balance >= 0)`). Transfers lock wallet rows
  with `SELECT ... FOR UPDATE` in ascending id order.
- Every write API that adds something or moves money takes an `Idempotency-Key`, stored in the same transaction as its effect;
  same key with a different body → 422.
- Every Kafka producer uses the transactional outbox. Every consumer is idempotent
  (`processed_events` in the same transaction as the effect), with retry, backoff and a DLQ.
- Every call to the bank carries an idempotency key. Webhooks: verify the HMAC signature,
  deduplicate by event id, handle out-of-order delivery.
- Ownership comes from the JWT `sub` (user UUID), never from ids sent by the client.

## Conventions

- Java package `com.financetracker.<service>`; banking-core modules are Spring Modulith
  packages (`expense`, `revenue`, `report`, `ledger`, `transfer`, ...), each owning its tables, no cross-module SQL.
- Plain SQL with `JdbcClient` (ADR-007); all times from the injected `Clock`.
- Errors are RFC 9457 ProblemDetail with a stable `code`.
- Every feature ships with tests: unit for logic, Testcontainers for DB/Kafka flows,
  including duplicate, out-of-order, concurrency and failure cases.
- Commit scopes: `identity`, `core`, `expense`, `revenue`, `report`, `ledger`, `customer`, `transfer`, `deposit`,
  `withdrawal`, `recon`, `admin`, `notification`, `bank-sim`, `common-money`, `web`,
  `deploy`, `infra`, `e2e`, `ci`, `deps`, `docs`.

## Do not

- Commit secrets: config comes from `deploy/.env` (see `deploy/.env.example`); on AWS from
  SSM Parameter Store. Never read `services/identity-service/legacy-local-config/`.
- Edit an applied Flyway migration; add a new `V<n>__*.sql` instead.
- Push, merge to `main` or deploy unless the owner asks.
