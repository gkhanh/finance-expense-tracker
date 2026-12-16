# Test plan — Finance Tracker

## Levels

| Level | Scope | Tools | Runs in CI | Needs Docker |
|---|---|---|---|---|
| Unit | `Money`, OTP/TOTP maths, ciphers, cursors, pure rules | JUnit 5, AssertJ, jqwik (property tests) | yes | no |
| Integration | One service against real Postgres, Kafka and Redis: HTTP API, SQL, triggers, consumers, relays | Spring Boot test, Testcontainers | yes | yes |
| Architecture | Module boundaries of banking-core | Spring Modulith `ApplicationModules.verify()` | yes | no |
| Web unit | Services, interceptor, components | Angular `ng test` (Vitest) | yes | no |
| End to end | The whole Compose stack through Nginx | `deploy/scripts/smoke-test.py` | yes (`stack` job) | yes |
| Load | Throughput and latency targets, ledger correct afterwards | k6, `deploy/scripts/load-test.sh` | no, on demand | yes |
| Attack | Customers can keep working during floods, guessing and swarms, on 1 GB of memory | k6, `deploy/scripts/small-server.sh` | no, on demand | yes |

## What must be tested

| Area | Critical cases |
|---|---|
| Money | overflow throws, currencies never mix, debit/credit pairs sum to zero |
| Sign-in and sessions | 2FA attempt limits, code replay, parallel verification, refresh-token reuse, enumeration |
| Ledger | append-only triggers, unbalanced entry fails at commit, no negative balance, cached balance = −sum(postings) |
| Transfers | idempotent replay, same key with another body, parallel same key, limits, 1,000 concurrent transfers keep total money constant without deadlocks |
| Consumers | duplicate event, unknown event type, malformed message → DLQ, failure → retries → DLQ |
| Outbox | Kafka down keeps rows; published once acknowledged; old rows cleaned up |
| Bank (M3) | timeout after the bank paid, duplicate and out-of-order webhooks, bad signatures, failed payout reversal |
| Notifications (M4) | duplicate event, address unknown yet, mail server down, other people's entries |
| Reconciliation (M4) | lost, late and duplicate movements, wrong amount, midnight, bank down, repeated run |
| Back office (M4) | each role reaches only its part, freeze against running transfers, every change logged once |
| Account closure (M4) | money or withdrawal left, racing transfer, duplicate event, retired username, nothing personal left |
| Observability (M5) | id from request to consumer, metrics show a planted problem, alert rules fire (`promtool test rules`) |
| Deployment (M5) | missing image, version that never gets healthy, forged client address (rehearsed by hand) |
| Backups (M5) | drill on the newest backup; a damaged file and a changed balance are noticed |
| Hardening (M5) | nine forbidden statements as `core_app`, previous webhook secret, flood at the edge |

Each old-app bug has a named regression test: see `docs/learn/M1.md`, section 4.

## How to run

```bash
export JAVA_HOME="$HOME/.jdks/temurin-25"
./gradlew build                                        # all JVM tests
./gradlew :services:banking-core:test --tests '*Transfer*'   # one area
./gradlew build --rerun-tasks --no-build-cache         # really rerun (release gate)
cd web && npx ng test --watch=false
python3 deploy/scripts/smoke-test.py                   # against a running stack
deploy/scripts/backup.sh && deploy/scripts/restore-drill.sh   # can the data come back?
```

## Test data and fixtures

- Every test creates its own users with random names, so tests never share data and the
  database is never wiped (the ledger cannot be deleted anyway).
- Time comes from a `MutableClock` bean that tests move forward (expiry, daily limits).
- Secrets in `application-test.yml` are fixed test values, valid only inside test containers.
- Tokens in banking-core tests are signed by a test key served from a local JWKS endpoint.
- No real personal data anywhere; emails are `@example.com`.
