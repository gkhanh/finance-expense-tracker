# v1 compared with today: every change, and why

**Old:** tag `v1-expense-tracker` (17 Dec 2025). **New:** `dev` on 16 Dec 2026.

| If you want | Read |
|---|---|
| The picture in 5 minutes | Sections 1 and 2 |
| To look up one change | Section 3, by area |
| What was wrong in v1 | Section 4 |
| An honest view for interviews | Sections 5, 6 and 7 |
| Where an old file went | Section 8 |

The v1 findings come from reading the code; none was reproduced against a running app. To see an
old file: `git show v1-expense-tracker:<path>`.

---

## 1. The summary

**The notebook is still the core, and a wallet was added.** In v1 you typed in what you earned and
spent. You still do, with the same screens. New is a wallet that moves (demo) money between people and
a simulated bank. A wrong number in a notebook is annoying; in a wallet it is lost money. Most other
changes follow from that. The first version of the rebuild had dropped the notebook; M7 brought it back.

| Area | v1 | Now | Main reason |
|---|---|---|---|
| Product | Track expenses and income | The same, plus a wallet: deposit, send, withdraw | Expansion |
| Backend | 1 Spring Boot app | 4 services | Keep money, logins and emails from affecting each other |
| Database | MongoDB, no password | PostgreSQL, one database per service | Transactions and rules the database enforces |
| Money | `double`, shown in USD | Whole đồng in a `long` | Exact sums |
| Balance | All records loaded and added up in Java | Tracker: added up by the database. Wallet: double-entry ledger + stored balance | Fast and explainable |
| Sign-in | Two steps that were not linked | Two steps linked by a challenge | Closes an account takeover |
| Session | One 24-hour token | 15-minute token + refresh cookie | A stolen token dies quickly |
| Errors | Almost always 500 | Correct status + stable `code` | The app can react; nothing leaks |
| Backend tests | 0 | 295 tests | Bugs are noticed |
| Automation | None | CI on every push | Broken code is caught early |

**The lesson behind most v1 flaws: nothing enforced the rules.**

| Habit in v1 | What it led to | Rule used now |
|---|---|---|
| Trust what the client sends (username, role, record id) | Account takeover, overwritten data | Identity comes from the server's challenge or the signed token |
| Check in Java, then write | Two requests at once both pass the check | The database enforces it (unique index, `CHECK`, conditional `UPDATE`) |
| Use the database object as request and response | Secrets sent out, ids accepted | Separate request and response types |
| Use the username as owner key | A new user inherits old data | Permanent UUID |
| No backend tests | Nobody noticed | A regression test per security bug |

---

## 2. Two examples that explain most of it

### Example A: signing in

```
v1    1. POST /login       {username, password}   -> "now enter your code"
      2. POST /verify-2fa-oauth {username, code}  -> token
         Step 2 never knew if step 1 had happened. Skip step 1, guess the code, you are in.

Now   1. POST /login        {login, password}              -> challengeId (random, 10 minutes)
      2. POST /login/verify {challengeId, method, code}    -> token + refresh cookie
         No challengeId without a correct password. Five wrong codes and it is dead.
```

### Example B: changing a balance

```
v1    Save a record. To show the balance, load every record and add them up.
      Edit or delete a record and the past changes without a trace.

Now   Alice sends Bob 50,000 ₫, in ONE database transaction:
        1. remember the Idempotency-Key       (a retry will not send twice)
        2. lock both wallets, in a fixed order (no race, no deadlock)
        3. check limits and balance
        4. write the entry: Alice +50,000, Bob -50,000   (debit +, credit -; must sum to 0)
        5. update both stored balances
        6. save the event "TransferCompleted" (Kafka gets it afterwards)
      All of it happens, or none of it.
```

Why Alice's side is `+`: a wallet is money the bank **owes** the customer. Details:
[02-money-flow.md](02-money-flow.md).

---

## 3. Every change, by area

### 3.1 Screens

| v1 screen | Now |
|---|---|
| Login, register, forgot password | Kept, rewritten for the new sign-in. Signed-in users are redirected away |
| Dashboard: net balance, monthly totals, trend and category charts | Kept, in đồng; the trend also shows the amounts |
| Expenses (list, add, edit) | Kept |
| Revenues (list, add, edit) | Kept |
| Settings: avatar, delete account | Avatar kept. "Delete account" became **Close account**: only with an empty wallet |
| – | **New:** Wallet, Send money, Add money, Withdraw, History, Notifications |
| – | **New, for staff only:** Operations, Customers, Activity |

### 3.2 API endpoints

**Sign-in and profile**

| v1 | Now | What changed |
|---|---|---|
| `POST /api/auth/register` | same path | No `role` field; email must be unused; returns public fields only |
| `POST /api/auth/login` | same path | Username **or** email; returns a `challengeId` |
| `POST /api/auth/send-2fa-email-otp` | `POST /api/auth/login/email-code` | Needs the challenge, not a username; at most 3 codes |
| `POST /api/auth/verify-2fa` and `/verify-2fa-oauth` | `POST /api/auth/login/verify` | Two copies became one |
| `POST /api/auth/oauth` | `POST /api/auth/google` | Google token fully checked |
| `POST /api/auth/forgot-password` | `POST /api/auth/password/forgot` | Same answer for unknown emails |
| `POST /api/auth/reset-password` | `POST /api/auth/password/reset` | Bound to a challenge; signs out every device |
| `GET /api/auth/config` | same path | – |
| `GET /api/users/me` | same path | No password hash, no TOTP secret |
| `POST` / `DELETE /api/users/avatar` | `PUT` / `DELETE /api/users/me/avatar` | Content checked, 2 MB limit |
| `GET /uploads/**` | `GET /api/avatars/{key}` | Safe headers |
| `DELETE /api/users/me` | `POST /api/accounts/me/closure` | Refused while money is left; then personal data is erased in every service |
| – | `POST /api/auth/refresh`, `/logout` | New |
| – | `POST /api/users/me/step-up` | New: enter a code again before a large withdrawal |
| – | `GET /.well-known/jwks.json` | New: public key other services use to check tokens |

**Money and the rest**

| v1 | Now |
|---|---|
| 5 endpoints under `/api/expenses`, 5 under `/api/revenues` | Same paths. Lists come in pages; adding needs an `Idempotency-Key`; the date filter, which no screen used, is gone |
| `GET /api/reports/summary`, `/trend`, `/breakdown` | Same paths; `/trend` has amounts as well as percent |
| `GET /welcome` | Removed |
| – | `GET /api/accounts/me`, `GET /api/transactions`, `GET /api/transactions/{id}` |
| – | `POST /api/transfers`, `GET /api/transfers/{id}`, `GET /api/customers/lookup` |
| – | `GET /api/deposits/account`, `POST /webhooks/bank` (called by the bank) |
| – | `POST /api/withdrawals`, `GET /api/withdrawals`, `GET /api/withdrawals/{id}` |
| – | `GET /api/notifications`, `PUT .../{id}/read`, `PUT .../read-all` |
| – | Staff only, under `/api/admin`: reconciliation, payouts that need attention, customers (freeze), log of staff actions, security events |
| – | Local demo only: `/api/sandbox`, `/api/sandbox/top-up`, `/api/sandbox/bank-transfer` |

### 3.3 Data

| v1 collection | Now |
|---|---|
| `users` | `users` + `oauth_identities` (Google links kept separately) |
| `two_factor_setup_tokens`, `password_reset_tokens` | One table, `auth_challenges` |
| `expenses`, `revenues` | Tables of the same name. Wallet money lives in `accounts`, `journal_entries`, `postings` |
| – | `refresh_tokens`, `audit_log`, `retired_usernames` |
| – | `customers`, `transfers`, `virtual_accounts`, `deposits`, `withdrawals` |
| – | Reliability: `outbox`, `processed_events`, `idempotency_keys`, `bank_webhooks`, `shedlock` |
| – | Reconciliation and staff: `recon_runs`, `recon_issues`, `admin_actions` |
| – | Notifications: `recipients`, `notifications`, `emails` |
| – | The simulated bank: `virtual_accounts`, `payouts`, `statement_lines`, `webhooks` |

| Topic | v1 | Now |
|---|---|---|
| Schema | Whatever Java saved | Versioned Flyway migrations |
| Duplicates | Checked in Java; a startup job deleted extra users | Unique indexes |
| Owner of a record | Username | UUID |
| Time | Server's local time | UTC instants from a `Clock` that tests can move |
| Old data | – | **Not migrated.** v1 users and records do not exist in the new app |

Why: [ADR-002](adr/002-postgresql-instead-of-mongodb.md) (database),
[ADR-007](adr/007-plain-sql-with-jdbcclient-in-identity.md) (plain SQL).

### 3.4 Sign-in and security

| Topic | v1 | Now |
|---|---|---|
| 2FA code attempts | Unlimited | 5 per challenge |
| Reusing an app code | Possible while valid | Each code works once |
| Emailed codes | `java.util.Random`, stored as plain text | `SecureRandom`, stored as an HMAC |
| TOTP secret | Plain text in the database | Encrypted (AES-GCM) |
| QR code | Drawn by `api.qrserver.com` | Drawn in the browser |
| Token signature | HS256: one shared secret signs and checks | RS256: private key signs, public key checks |
| Token lifetime | 24 hours | 15 minutes |
| Staying signed in | `sessionStorage`, readable by any script | Refresh token in an HttpOnly cookie, replaced at every use |
| Stolen session | Nothing could stop it | Reusing an old refresh token ends that session |
| Rate limits | None | Per account and per IP, in Redis |
| Password rules | 10+ characters, mixed | Same, with a 72 maximum (bcrypt ignores the rest) |
| Username rules | 3–20, any character | 3–32, letters, digits, `.` `_` `-` |
| Role names | `USER`, or whatever was sent | `CUSTOMER`, `FINANCE`, `ADMIN`, set by the server |
| CORS | Two conflicting configurations | None needed: one origin |
| Security headers | None of our own | CSP, `nosniff`, no framing |
| Audit trail | None | `audit_log` |

Why: [ADR-005](adr/005-rs256-access-tokens-and-jwks.md),
[ADR-006](adr/006-refresh-token-rotation-in-httponly-cookie.md), [learn/M1.md](learn/M1.md).

### 3.5 Money (all new)

| Piece | The problem it solves | Decision |
|---|---|---|
| `Money` type | Rounding errors, mixed currencies, silent overflow | [learn/M0.md](learn/M0.md) |
| Double-entry ledger, append-only | "Where did this balance come from?" | [ADR-008](adr/008-double-entry-ledger-with-cached-wallet-balances.md) |
| `CHECK (balance >= 0)` | Overdraft, even if the code has a bug | ADR-008 |
| Locks in a fixed order | Two payments spending the same money; deadlocks | [ADR-009](adr/009-pessimistic-wallet-locks-in-id-order.md) |
| `Idempotency-Key` | A double click or retry paying twice | [ADR-010](adr/010-idempotency-keys-stored-with-the-effect.md) |
| Limits | 1,000 to 50,000,000 ₫ per transfer, 100,000,000 ₫ a day | `application.yml` |
| Signed webhooks | A fake "you received money" message | [ADR-012](adr/012-signed-bank-webhooks-with-an-inbox.md) |
| Withdrawal states | The bank does not answer: was it paid or not? | [ADR-013](adr/013-withdrawal-state-machine-and-payout-dispatcher.md) |
| Nightly reconciliation | Our book and the bank's book drift apart unnoticed | [ADR-015](adr/015-daily-reconciliation-reports-never-corrects.md) |
| Separate owner of the tables | The application itself could change the ledger | [ADR-019](adr/019-separate-owner-for-the-ledger-tables.md) |

### 3.6 Services and messages between them

| Service | Job | v1 equivalent |
|---|---|---|
| `identity-service` | Users, sign-in, tokens, avatars | The `auth` package |
| `banking-core` | Wallets, ledger, transfers, deposits, withdrawals, reconciliation, staff | None |
| `notification-service` | Emails and feed for money events | None |
| `bank-simulator` | Pretends to be the partner bank, including its failures | None |

Services tell each other what happened through Kafka. Three rules keep that reliable:
- **Outbox:** the event is saved in the same transaction as the change, so it cannot be lost.
- **Processed events:** each consumer remembers what it handled, so a repeat does nothing.
- **Dead-letter topic:** a message that keeps failing is set aside and does not block the rest.

Why: [ADR-001](adr/001-split-services-by-consistency-boundary.md) (the split),
[ADR-004](adr/004-transactional-outbox-with-polling-relay.md) (outbox),
[ADR-011](adr/011-modulith-modules-and-local-customer-projection.md) (modules).

### 3.7 Code structure

| Topic | v1 | Now |
|---|---|---|
| Package | `com.example.finance_tracker` | `com.financetracker.<service>` |
| Controllers | Contained the logic (`AuthController`: 369 lines) | Thin; logic in services |
| Request and response | Database entities, `Map<String, Object>` | Java records |
| Database access | Spring Data MongoDB | SQL with `JdbcClient` |
| Module boundaries | Packages, not checked | Spring Modulith; a test fails on a violation |
| Errors | `{"message": ...}` | ProblemDetail with a `code` |
| Finding a request in the logs | Not possible | Correlation id |
| Email sending | Request waited for the mail server | Background thread or job |
| Removed libraries | – | Lombok, jjwt, OAuth2 client, Spring Data MongoDB |

### 3.8 Web app

| Topic | v1 | Now |
|---|---|---|
| Folder | `finance_tracker_client/` | `web/` (still Angular 21 and Tailwind) |
| Access token | `sessionStorage` | Memory only |
| Page reload | Token read from storage | New token through the refresh cookie |
| Expired token | Calls failed | Refreshed once, then retried |
| API address | Port 8080 in development | Always `/api` on the same origin |
| Double click on Send | – | Same key, so one transfer |
| Startup error page | `innerHTML` | `textContent` (cannot inject HTML) |
| Google button | Startup error if not configured | Hidden if not configured |

### 3.9 Running it

| Topic | v1 | Now |
|---|---|---|
| Compose file | Root: MongoDB, backend, frontend | `deploy/`: Postgres, Kafka, Redis, Mailpit, 4 services, Nginx |
| Open ports | 27017, 8080 and 80, on every network interface | `127.0.0.1` only |
| Readiness | "Started" | Healthchecks |
| Versions | `mongo:latest`, `nginx:alpine`, early-access JDK | Versioned images |
| Container user (backend) | root | Non-root, runtime-only Java |
| Secrets | `application.properties`, filled in by hand | `deploy/.env`, generated by a script |
| Email in development | Real Gmail account | Mailpit catches everything |
| Nginx | Forwarded everything to one backend | Routes by path to three services, limits requests per address |
| Monitoring | None | Prometheus metrics, alerts, a Grafana dashboard ([learn/M5.md](learn/M5.md)) |
| Deployment | By hand | Script with health check and automatic rollback ([ADR-017](adr/017-one-server-deployed-through-ssm.md)); not run on AWS yet |
| Backups | None | Nightly, with a restore drill ([ADR-018](adr/018-nightly-dumps-and-a-restore-drill.md)) |
| Load test | None | k6: 1,100 requests a second without an error on one computer ([learn/scaling.md](learn/scaling.md)) |

### 3.10 Tests, CI and repo

| Topic | v1 | Now |
|---|---|---|
| Backend tests | 0; the Docker build skipped them | `common-money` 33, identity 110, banking-core 127, bank-simulator 10, notifications 15 |
| Web tests | 7 (3 never passed) | 57 |
| Integration tests | None | Real Postgres, Kafka and Redis in containers |
| End-to-end test | None | `smoke-test.py` |
| CI | None | GitHub Actions |
| Build | One Gradle project | Multi-project, one version list ([ADR-003](adr/003-gradle-multi-project-build.md)) |
| Spring Boot | 4.0.0 | 4.2.0 |
| Branches | `main` | `dev` for work, `main` for finished milestones, a tag per version |
| Docs | 3 READMEs | Architecture, ADRs, designs, learning notes |

Counts for today are from a full test run; all of them pass.

---

## 4. What was wrong in v1

### Critical

**4.1 Any account could be taken over knowing only the username.**
`/verify-2fa-oauth` gave a token for `{username, code}` (Example A). It worked for password
accounts too. With unlimited attempts and about 3 valid codes at a time, an attacker needs around
330,000 guesses on average, which a script can do. *Fix:* challenge with 5 attempts.
*Test:* `LoginIntegrationTest.aChallengeAllowsFiveAttemptsThenDiesEvenForTheRightCode`.

**4.2 Password reset codes could be guessed.**
Predictable random numbers, a lookup by the code alone, unlimited attempts, and "Email not found"
told attackers who had an account. *Fix:* section 3.4. *Test:* `PasswordResetIntegrationTest`.

**4.3 Creating a record could overwrite someone else's.**
The request body was the database object, so it could include an `id`:

```java
// v1: ExpenseService
expense.setUserId(userId);               // owner replaced...
return expenseRepository.save(expense);  // ...but an existing id REPLACES that document
```

Read, update and delete checked the owner; create did not. Revenues had the same hole. The first
audit ([learn/M0.md](learn/M0.md)) missed this one. *Fix:* request types have no `id`.

**4.4 Secrets were sent out.**
`GET /users/me` returned the password hash and the TOTP secret; with that secret anyone can
generate valid codes. The web app also sent the secret to a third-party QR website.
*Test:* `RegistrationIntegrationTest.registerReturnsOnlyPublicFields`.

**4.5 The database was open.**
MongoDB had no password and its port was published. If the firewall allowed it, anyone could read
or delete everything.

**4.6 An uploaded "avatar" could run code on the site.**
An `.html` file was accepted and served from the app's own address, where it could read the token.
*Test:* `AvatarIntegrationTest`.

### High and medium

| Flaw | Why it hurts |
|---|---|
| The client could choose its `role` | Anyone could register as `ADMIN`. v1 had no admin features, so it was a trap for later |
| Two accounts could share an email | Reset and Google login then failed for both |
| A startup job deleted "duplicate" users | Real data lost on restart |
| Google login did not check who the token was for, or that the email was verified | A token from another app worked here |
| Google login joined any account with the same email | Someone could register your email first and wait for you |
| Deleting an account left its records, owned by username | The next person with that username saw them |
| Every error became 500 with its internal message | Even a wrong password showed "An unexpected error occurred" |
| No way to end a session on the server | Logout and password reset did not stop a stolen token |
| Example config turned on mail debug logging | Codes could end up in logs |

### Design limits

- **`double` for money:** `0.1 + 0.2` is not exactly `0.3`.
- **Everything loaded into memory:** 8 queries for the dashboard summary, 16 for the trend chart,
  no pagination, no declared indexes.
- **No history:** records were edited in place, so a total could not be explained.
- **Copy-paste:** the two 2FA endpoints were nearly identical. The copy that lost the password
  check is flaw 4.1.
- **Unused safer code:** `AuthService.registerUser` checked the email; the controller never called it.

---

## 5. What v1 did well

bcrypt passwords, mandatory 2FA, strong password rules, input validation, owner checks on read,
update and delete, random avatar names, a multi-stage Docker build, Nginx in front. The idea was
sound; the enforcement was missing.

## 6. What the new design costs

- **More to run:** four services plus Postgres, Kafka, Redis and Nginx. One application could carry
  this load, and [ADR-001](adr/001-split-services-by-consistency-boundary.md) says so. Part of the
  reason for the split is learning.
- **More to understand:** about 11,000 lines of main Java and 7,000 of tests, against 2,000 in v1.
- **Small delays:** just after sign-up the wallet may not exist yet (`account_not_ready`).
- **Duplicated code:** outbox, error handling and correlation ids are copied between services.
- **The core was lost for three days:** the plan for the rebuild replaced the tracker instead of adding to
  it. It is back, and its v1 bugs (`double`, overwriting by id) have tests now.

## 7. What is still missing

| Gap | Risk | Where |
|---|---|---|
| Step-up 2FA is per transfer: many transfers just under 10,000,000 ₫ pass without a new code | A stolen token can still send up to the daily limit of 100,000,000 ₫ | `StepUp` |
| An emailed code works even if an authenticator app is set up | Whoever controls the mailbox can reset the password and pass 2FA | `LoginService.verify` |
| Rate limits stop working if Redis is down (chosen on purpose) | Password guessing is unlimited during that time | `RateLimiter` |
| Registration says when a username or email is taken | Reveals who has an account | `RegistrationService` |
| Never deployed to a real AWS account | HTTPS, rollback, backups and several servers were only rehearsed on one computer | `docs/runbooks/` |

---

## 8. Where every v1 file went

"Rewritten" means new code doing the same job.

**Backend** (`finance_tracker/src/main/java/com/example/finance_tracker/`)

| v1 | Now |
|---|---|
| `FinanceTrackerApplication` | `IdentityApplication`; the user-deleting job is gone |
| `WelcomeController` | Removed |
| `auth/controller/AuthController` | Split: `AuthController`, `LoginService`, `RegistrationService`, `PasswordResetController`, `GoogleLoginController` |
| `auth/controller/UserController` | `UserController`, `AvatarController`, `AvatarService` |
| `auth/dto/*` | `AuthDtos`, `RegisterRequest` |
| `auth/jwt/*` | `AccessTokenIssuer`, `JwksController`; checking is done by Spring Security |
| `auth/model/*`, `auth/repository/*` | `User`, `UserRepository`, `ChallengeRepository` |
| `auth/service/AuthService` | `TotpService`, `RegistrationService` |
| `auth/service/EmailService` | `SmtpMailer` |
| `auth/service/OAuthService` | `GoogleLoginService`, `GoogleIdTokenDecoder` |
| `auth/service/UserDetailsServiceImpl` | Removed; roles come from the token |
| `config/SecurityConfig`, `GlobalExceptionHandler` | Rewritten, one per service |
| `config/CorsConfig`, `MongoConfig`, `WebConfig` | Removed |
| `expense/*`, `revenue/*`, `report/*` | Modules `expense`, `revenue`, `report` in banking-core, rewritten |

**Web** (`finance_tracker_client/src/app/` is now `web/src/app/`)

| v1 | Now |
|---|---|
| `login`, `register`, `forgot-password`, `dashboard`, `settings`, `shared/sidebar` | Rewritten; most styles kept |
| `expense/*`, `revenue/*` | Same folders, rewritten; same look |
| `services/data` | `services/data`; the wallet is in `services/banking.service` |
| `services/auth`, `token`, `user.service`, interceptor, guard, `config` | Rewritten |

**Everything else**

| v1 | Now |
|---|---|
| `docker-compose.yml` | `deploy/docker-compose.yml` |
| Both `Dockerfile`s, `nginx.conf` | One `Dockerfile` per service, `web/nginx/` |
| `build.gradle`, `settings.gradle`, wrapper | Root build, `buildSrc/`, `gradle/libs.versions.toml` |
| `application.properties.example` | `application.yml` per service, `deploy/.env.example` |
| Backend `package.json`, `package-lock.json` | Removed (a Java project did not need them) |
| `uploads/` | Removed; avatars are stored by `identity-service` in a Docker volume |
| `finance_tracker/README.md`, `finance_tracker_client/README.md` | Moved almost unchanged, then rewritten in 0.5 |
