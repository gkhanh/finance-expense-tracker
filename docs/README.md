# Start here: what changed, and how to read these docs

**New here, or preparing for an interview? Use the [learning guide](learning-guide.md):** 12 steps in order,
with the problems met on the way. This page is the short overview.

You do not need to read everything. Follow the path that fits the time you have.

## 1. What changed, in one minute

| | v1 (tag `v1-expense-tracker`) | Now |
|---|---|---|
| Product | Track your expenses and income | A wallet: deposit, send, withdraw |
| Shape | One Spring Boot app | `identity-service`, `banking-core`, `notification-service`, `bank-simulator` |
| Database | MongoDB | PostgreSQL, one database per service |
| Money | `double` | `long` minor units, double-entry ledger |
| Login | 24-hour token | 15-minute token + rotating refresh cookie, challenge-based 2FA |
| Between services | none | Kafka, with an outbox and idempotent consumers |
| Backend tests | none | unit + Testcontainers integration tests |

Built in this order (each step is one version):

| Step | Version | Added |
|---|---|---|
| M0 | 0.1 | Repo layout, Gradle multi-project, `Money`, Docker infrastructure, CI |
| M1 | 0.2 | Sign-in rebuilt, v1 security bugs fixed |
| M2 | 0.3 | Wallets, ledger, P2P transfers |
| M3 | 0.4 | Deposits and withdrawals through a simulated bank |
| M4 | 0.5 | Notifications, daily reconciliation, back office, account closure |
| M5 | 0.6 | Metrics and alerts, deployment with rollback, backups, hardening |
| M6 | 1.0 | Load test, several instances, interview pack |

## 2. Reading paths

### 30 minutes: get the picture
1. [v1-review.md](v1-review.md) sections 1, 2 and 7: what changed, two examples, what is missing.
   Use section 3 later, to look up any single change.
2. [01-problem.md](01-problem.md): what the app must do and why it is hard.
3. [02-money-flow.md](02-money-flow.md): the ledger. Everything in banking depends on it.
4. [architecture.md](architecture.md): the services and main flows today.

### One session per topic: be able to explain it
Do one row at a time, in this order. For each: read the learning note, open the code, then answer
the note's interview questions **with the file closed**.

| # | Topic | Read | Then open |
|---|---|---|---|
| 1 | Login, 2FA, sessions | [learn/M1.md](learn/M1.md) | `LoginService`, `SessionService` |
| 2 | Ledger and transfers | [learn/M2.md](learn/M2.md) | `TransferService`, `Ledger`, `V1__core_schema.sql` |
| 3 | Bank, webhooks, withdrawals | [learn/M3.md](learn/M3.md) | `WithdrawalService`, `PayoutDispatcher` |
| 4 | Notifications, reconciliation, staff, closure | [learn/M4.md](learn/M4.md) | `EventsListener`, `ReconciliationService`, `BackOffice`, `ClosureService` |
| 5 | Running it: alerts, deployment, backups | [learn/M5.md](learn/M5.md) | `deploy.sh`, `restore-drill.sh`, `alerts.yml`, `V6__application_role.sql` |
| 6 | Foundations | [learn/M0.md](learn/M0.md) | `libs/common-money` |

Start with row 2 if you only have time for one: it is the heart of the project.

### When you wonder "why was it done this way?"
Look in the [decision records](adr/README.md). One page per choice, with the rejected
alternatives. Most asked: 001 (service split), 004 (outbox), 008 (ledger), 009 (locking),
010 (idempotency).

## 3. What each kind of document is for

| File | Answers | Trust it for |
|---|---|---|
| `architecture.md` | What exists now? | Current state |
| `../CHANGELOG.md` | What did each version add? | History |
| `learn/Mx.md` | What was built, why, what can fail? | Studying |
| `adr/NNN-*.md` | Why this option? | Reasons, at the time of the decision |
| `design/Mx.md` | What was planned before coding? | Intent; check its "Changes during implementation" |
| `../PLAN.md` | Where is this going? | Goals only, **not** what exists |
| `runbooks/*.md` | What do I do when ...? | Commands on the running system |
| `interview/*.md` | Can I explain it? | Practising |
| `test-plan.md`, `workflow.md` | How to test, branch, release | Daily work |

When two disagree: **code and tests > `architecture.md` > learning note > design > `PLAN.md`.**

## 4. Known errors in the existing docs

| Where | It says | Actually |
|---|---|---|
| `../README.md` diagram, `../PLAN.md` | Nginx does TLS | Caddy in front of it does, in production only |
| `../PLAN.md` | Spring Data JPA | Plain SQL with `JdbcClient` (ADR-007) |
| `learn/M0.md` to `learn/M3.md`, first lines | `feature/*` and `release/*` branches | Deleted after merging; use the tags |
| `../PLAN.md`, ADR-001 | Shared `common-events` and similar libraries | Only `common-money` exists |
| `workflow.md`, `test-plan.md`, `../CLAUDE.md` | `JAVA_HOME="$HOME/.jdks/temurin-25"` | That folder is missing on your Mac. Use `export JAVA_HOME=$(/usr/libexec/java_home -v 25)` |

## 5. Reading the code

Follow one request from the outside in, not folder by folder. For a transfer:

1. `TransferController`: HTTP, and the `Idempotency-Key` header
2. `IdempotentRequests`: opens the transaction, replays a repeated request
3. `TransferService`: checks, locks, limits
4. `Ledger` and `V1__core_schema.sql`: entries, and the database guards
5. `OutboxWriter`, then `OutboxRelay`: the event reaches Kafka
6. `notification/messaging/EventsListener`: the other side
7. `TransferConcurrencyIntegrationTest`: the proof

Tests are the fastest documentation: their names are sentences about behaviour.

```bash
git log --reverse --first-parent --oneline v1-expense-tracker..dev   # the story, in order
git show <commit>                                                   # one step, with its reason
```

## 6. Check yourself

Answer aloud without looking. If one fails, read the linked note.

1. Why can a transfer not be done safely across two services? ([ADR-001](adr/001-split-services-by-consistency-boundary.md))
2. Two requests spend the same balance at once. What stops the second? ([learn/M2.md](learn/M2.md))
3. The client times out and retries a transfer. Why is money sent only once? ([learn/M2.md](learn/M2.md))
4. The bank call times out during a withdrawal. Why not refund at once? ([learn/M3.md](learn/M3.md))
5. The service crashes after saving but before publishing the event. What happens? ([ADR-004](adr/004-transactional-outbox-with-polling-relay.md))
