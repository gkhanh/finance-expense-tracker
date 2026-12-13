# Instructions for the coding agent

The owner is learning Java, system design and fintech engineering through this project, and
wants to explain every decision in a job interview. Build it, but make every step explainable.
All docs are written in English.

## How to work
- Follow `PLAN.md`. Work one milestone at a time.
- Before coding a milestone, write a short design in `docs/design/Mx.md` (components, tables,
  events, failure cases) and get the owner's OK (or proceed if the owner said to keep going).
- Follow the git workflow skill in `.claude/skills/git-workflow/SKILL.md`: feature branches off
  `dev`, one commit per finished feature and one per passing test suite, release branches
  `release/X.Y`, only released code on `main`, tags `vX.Y.Z`.
- After each milestone, write `docs/learn/Mx.md`: what was built, why each design choice,
  which failure scenarios are handled and how, 5 interview questions with answers, and
  "rebuild it yourself" steps.
- When a choice has trade-offs, write an ADR in `docs/adr/NNN-title.md` instead of deciding silently.

## Hard rules
- Money is `long` minor units plus a currency code (DB `BIGINT` + `CHAR(3)`; VND only for now).
  Never `double`, `float` or `BigDecimal` for amounts. All money arithmetic goes through
  `libs/common-money` (`Money`).
- The ledger is append-only (a DB trigger blocks UPDATE/DELETE). Corrections are reversing
  entries. The postings of every journal entry sum to 0.
- Customer balances never go negative (`CHECK (balance >= 0)`). Transfers lock account rows with
  `SELECT ... FOR UPDATE` in ascending id order.
- Every write API takes an `Idempotency-Key`, stored in the same transaction as its effect.
  Same key with a different body returns 422.
- Every Kafka producer uses the transactional outbox. Every consumer is idempotent
  (`processed_events` in the same transaction as the effect), with retry, backoff and a DLQ.
- Every call to the bank carries an idempotency key. Webhooks: verify the HMAC signature,
  deduplicate by event id, and handle out-of-order delivery.
- Never trust ids sent by the client for ownership; use the JWT `sub` (the user's UUID).
- Every feature ships with tests: unit tests for logic, Testcontainers integration tests for
  DB/Kafka flows, including duplicate, out-of-order, concurrency and failure cases.
- No secrets in the repo: use `.env` (git-ignored) and `*.example` files.

## Build and run
- JDK 25 is required to run Gradle. On this machine: `export JAVA_HOME="$HOME/.jdks/temurin-25"`.
- `./gradlew build` runs all unit and integration tests (Docker must be running).
- `docker compose -f deploy/docker-compose.yml up -d` starts the infrastructure.
