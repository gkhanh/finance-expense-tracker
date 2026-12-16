# Finance Tracker

A personal finance tracker: write down what you spend and what you earn, such as your salary, and see
your balance, the trend over six months and where your money goes.

It is also a learning project in Java, system design and fintech engineering, so it grew a **wallet** in
the style of PayPal or Revolut: deposit by bank transfer, send money to other users instantly, and
withdraw to a bank. Every movement in the wallet goes through a double-entry ledger, and a daily job
reconciles it with the (simulated) partner bank.

The focus of the wallet is **correctness under failure**: no double spend, no double payout, no lost event,
and balances that always reconcile, at a load of thousands of concurrent users.

**To learn more, read [the learning guide](docs/learning-guide.md).**

## Architecture
```
 Browser (Angular) ──HTTPS──► Nginx edge (routing, rate limit)   [production: Caddy in front, for TLS]
                                 │ /api/auth/*          │ /api/*
                                 ▼                      ▼
                        identity-service          banking-core (modular monolith)
                                                  expense · revenue · report
                        users, 2FA, JWT + JWKS    account · ledger · transfer · deposit · withdrawal
                           │ outbox                  │ outbox          ▲ │ HTTP + signed webhooks
                           ▼                         ▼                 │ ▼
                     ──────────── Kafka (identity.events, banking.events) ────────────
                                         ▼                    bank-simulator (fake partner bank)
                                 notification-service
            Postgres 16 (one database per service) · Redis (rate limits)
```
Why it is split this way: [ADR-001](docs/adr/001-split-services-by-consistency-boundary.md).

## Status
| Milestone | Version | State |
|---|---|---|
| M0 Foundation: build, `Money`, infra, CI | 0.1 | ✅ Done |
| M1 identity-service on Postgres, security fixes | 0.2 | ✅ Done |
| M2 Accounts, ledger, P2P transfers | 0.3 | ✅ Done |
| M3 Deposits and withdrawals via the bank simulator | 0.4 | ✅ Done |
| M4 Notifications, reconciliation, back office, account closure | 0.5 | ✅ Done |
| M5 Metrics, alerts, deployment, backups, hardening | 0.6 | ✅ Built and rehearsed locally; the AWS deployment has not run yet |
| M7 Expenses, revenues and reports: the core of v1, back on the new foundation | 1.0 | ✅ Done |
| M6 Load test, scaling, interview pack | 1.0 | ✅ Goal reached on one computer; the AWS scale test has not run yet |

The full plan is in [PLAN.md](PLAN.md); the changes per release are in [CHANGELOG.md](CHANGELOG.md).

## Run it locally
Requirements: JDK 25, Docker, Node 24 (for the web app).

```bash
deploy/scripts/generate-dev-secrets.sh                 # creates deploy/.env and a JWT signing key
./gradlew build                                        # builds and tests everything (Docker must run)

# the whole app: infrastructure, the four services and the web app behind Nginx
docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
python3 deploy/scripts/smoke-test.py                   # end-to-end check through Nginx
```
On a computer or server with little memory, add `-f deploy/docker-compose.small.yml` after the first
file: about 1 GB instead of 1.8 GB ([how](docs/learn/small-server.md)).

Without `--profile app`, Compose starts only the infrastructure (for running services from
the IDE). Google sign-in and real email need `GOOGLE_CLIENT_ID` and `MAIL_*` in `deploy/.env`;
without them, the Google button is hidden and emails land in Mailpit. Locally
(`SANDBOX_ENABLED=true`) "Add money" can ask the bank simulator to send a transfer in, and the
dashboard has a demo top-up. Withdrawals to an account number starting with `000` always fail
(to see a reversal); `PUT /v1/chaos` on the simulator turns on more failures.

The back office needs a staff account. Register a new user (staff have no wallet), then:
`deploy/scripts/set-role.sh <username> ADMIN` (or `FINANCE`), and sign in.

| Tool | Address |
|---|---|
| Web app (through Nginx) | http://localhost:8080 |
| identity-service (direct) | http://localhost:8081 |
| banking-core (direct) | http://localhost:8082 |
| notification-service (direct) | http://localhost:8084 |
| bank-simulator (direct, `Authorization: Bearer $BANK_API_KEY`) | http://localhost:8083 |
| Postgres | `localhost:5432` (databases `identity`, `core`, `notification`, `banksim`) |
| Kafka | `localhost:29092` |
| Redis | `localhost:6379` |
| Mailpit (caught emails) | http://localhost:8025 |
| Grafana (user `admin`, `GRAFANA_PASSWORD` in `deploy/.env`) | http://localhost:3300 |
| Prometheus, Alertmanager | http://localhost:9090, http://localhost:9093 |

The last two rows need the monitoring profile:
`docker compose -f deploy/docker-compose.yml --profile app --profile monitoring up -d --wait`.

## Repository layout
```
libs/        common-money: exact money arithmetic
services/    identity-service, banking-core, notification-service, bank-simulator
web/         Angular app
deploy/      docker compose, infra config, k6, terraform
docs/        problem, money flow, ADRs, designs, learning notes per milestone
```

## Learning docs
- **Start here:** [reading guide](docs/README.md) · [v1 compared with today](docs/v1-review.md)
- [01 – The problem](docs/01-problem.md) and [02 – Money flow and the ledger](docs/02-money-flow.md)
- [Architecture decisions](docs/adr/README.md)
- Per milestone: what was built, why, failure scenarios, interview Q&A, rebuild steps:
  [M0](docs/learn/M0.md) · [M1](docs/learn/M1.md) · [M2](docs/learn/M2.md) · [M3](docs/learn/M3.md) ·
  [M4](docs/learn/M4.md) · [M5](docs/learn/M5.md) ·
  [M6](docs/learn/M6.md) and [scaling](docs/learn/scaling.md) ·
  [1 GB server and attack test](docs/learn/small-server.md) ·
  [M7, expense tracking](docs/learn/M7.md)
- [Runbooks](docs/runbooks/README.md): deploy, restore, alerts, secrets
- The commit history tells the same story: `git log --reverse --first-parent dev` lists one
  merge per feature, and each commit message explains why the change was made.

## History
Finance Tracker started as a personal expense tracker (Spring Boot + MongoDB + Angular). That
version is preserved at tag `v1-expense-tracker`.
