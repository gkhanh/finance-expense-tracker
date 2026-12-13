# NeoBank

A personal banking system in the style of PayPal or Revolut, built step by step as a
learning project in Java, system design and fintech engineering. Customers hold a VND wallet,
deposit by bank transfer, send money to each other instantly, and withdraw to their bank.
Every movement goes through a double-entry ledger, and a daily job reconciles it with the
partner bank.

The focus is **correctness under failure**: no double spend, no double payout, no lost event,
and balances that always reconcile, at a load of thousands of concurrent users.

## Architecture
```
 Browser (Angular) ──HTTPS──► Nginx edge (TLS, routing, rate limit)
                                 │ /api/auth/*          │ /api/*
                                 ▼                      ▼
                        identity-service          banking-core (modular monolith)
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
| M1 identity-service on Postgres, security fixes | 0.2 | Next |
| M2 Accounts, ledger, P2P transfers | 0.3 | Planned |
| M3 Deposits and withdrawals via the bank simulator | 0.4 | Planned |
| M4 Notifications, reconciliation, back office | 0.5 | Planned |
| M5 Hardening and EC2 deployment | 0.6 | Planned |
| M6 Scale test (ALB + Auto Scaling + RDS) and interview pack | 1.0 | Planned |

The full plan is in [PLAN.md](PLAN.md); the changes per release are in [CHANGELOG.md](CHANGELOG.md).

## Run it locally
Requirements: JDK 25, Docker, Node 24 (for the web app).

```bash
cp deploy/.env.example deploy/.env                     # then change the passwords
docker compose -f deploy/docker-compose.yml up -d --wait
./gradlew build                                        # builds and tests everything
```

| Tool | Address |
|---|---|
| Postgres | `localhost:5432` (databases `identity`, `core`, `notification`, `banksim`) |
| Kafka | `localhost:29092` |
| Redis | `localhost:6379` |
| Mailpit (caught emails) | http://localhost:8025 |

## Repository layout
```
libs/        shared libraries (common-money, ...)
services/    identity-service, banking-core, notification-service, bank-simulator
web/         Angular app
deploy/      docker compose, infra config, k6, terraform
docs/        problem, money flow, ADRs, designs, learning notes per milestone
```

## Learning docs
- [01 – The problem](docs/01-problem.md) and [02 – Money flow and the ledger](docs/02-money-flow.md)
- [Architecture decisions](docs/adr/README.md)
- Per milestone: what was built, why, failure scenarios, interview Q&A, rebuild steps:
  [M0](docs/learn/M0.md)

## History
This repository started as a Finance & Expense Tracker (Spring Boot + MongoDB + Angular). That
version is preserved at tag `v1-expense-tracker`.
