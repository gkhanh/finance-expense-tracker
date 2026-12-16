# Learning guide: understand the whole system, step by step

Written for you, the owner of this project, as if you had never seen it. If you follow it to the end, you
can explain what this system does, why it is built this way, what went wrong on the way, and what is
still missing.

**Contents**
1. [How to use this guide](#1-how-to-use-this-guide)
2. [The system in plain words](#2-the-system-in-plain-words)
3. [Follow one transfer through the code](#3-follow-one-transfer-through-the-code)
4. [The reading path: 12 steps](#4-the-reading-path-12-steps)
5. [The problems we met, and why it is built this way](#5-the-problems-we-met-and-why-it-is-built-this-way)
6. [How to see everything that was done](#6-how-to-see-everything-that-was-done)
7. [From understanding to an interview](#7-from-understanding-to-an-interview)
8. [What is not finished, or not perfect](#8-what-is-not-finished-or-not-perfect)

---

## 1. How to use this guide

**Do not read all documents in one go.** There are about 50, and most are for looking things up. The 12 steps in
section 4 say which ones to read, in which order, and which to skip for now.

For each step:
1. **Read** the document.
2. **Open** the code it names. Read it with the document next to it.
3. **Try** it on the running app. Things you have seen stay in your head.
4. **Answer** the question with everything closed, aloud. If you cannot, read that part again. This is
   the step people skip, and the only one that shows whether you understood.

Plan one step per evening, 1 to 2 hours. Steps 4 and 6 deserve two evenings.

**Start the app once, now:**
```bash
export JAVA_HOME="$HOME/.jdks/temurin-25"        # on a Mac: $(/usr/libexec/java_home -v 25)
deploy/scripts/generate-dev-secrets.sh           # passwords and keys, only for your machine
docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
```
App: http://localhost:8080 · emails the app sends: http://localhost:8025. Register two users, add money on the Wallet page,
send some from one to the other. Now you know the product.

## 2. The system in plain words

You write down what you spend and earn, and the overview shows your balance and where the money goes.
That is the core, and the simple part ([learn/M7.md](learn/M7.md)). The rest of this guide is about the
expansion, the wallet, because that is where the hard questions are.

You have a wallet in đồng. You put money in with a bank transfer, send money to other users at once, and
withdraw it to your bank account. Staff can look at problems and freeze an account.

### The one idea to remember
> **Moving a number is easy. Being right when something fails in the middle is the whole project.**

The network drops after you pressed Send. The bank does not answer. The same message arrives twice. The
server stops between two steps. Nearly every part that looks complicated answers one
question of this kind. When you do not understand a part, ask: *what would go wrong without it?*

### The parts
```
 your browser
     │
   Nginx            the door: shows the web app, sends each request to the right service
     ├──► identity-service       who are you? Passwords, codes, sessions
     ├──► banking-core           the money: wallets, ledger, transfers, deposits, withdrawals
     │        ▲  │
     │        │  └──► bank-simulator      plays the real bank, including its bad days
     └──► notification-service   emails and the list behind the bell

 Kafka      the post office between the services: "Alice sent Bob 10,000 ₫"
 Postgres   the memory. Every service has its own database and cannot open the others
 Redis      counts sign-in attempts
```
Why four services and not one, or ten? Each has a reason to be alone. Passwords are kept away from money.
A dead mail server must not stop payments. And everything about **money stays together**, because a
transfer must change two wallets at the same moment or not at all.

### Words you will meet
| Word | Meaning here |
|---|---|
| Transaction | A group of database changes: all of them happen, or none |
| Ledger | The book of all movements. Lines are added, never changed |
| Entry, posting | One movement ("Alice → Bob") and its lines (+10,000 and −10,000). They always add up to zero |
| Idempotent | Doing it twice has the same result as once |
| Idempotency key | A number the app sends with a payment, so a repetition is recognised |
| Event | A message about something that **has happened**: `TransferCompleted` |
| Outbox | A table where events wait until they are sent |
| Webhook | The bank calls us: "money has arrived" |
| Row lock | "I am working with this row, others please wait" |
| Reconciliation | Comparing our book with the bank's book, every night |
| 2FA, TOTP | A second proof at sign-in: the 6-digit code from your phone |
| Step-up | Asking for that code again before a large payment |
| ADR | A page that records one decision and the options we did not take |
| Testcontainers | Tests that start a real Postgres and Kafka for themselves |

## 3. Follow one transfer through the code

Alice sends Bob 10,000 ₫. Open each file while you read. This is the most useful hour of all.

| # | What happens | Where |
|---|---|---|
| 1 | The app creates a random **idempotency key** and sends the request | `web/src/app/components/send-money` |
| 2 | Nginx checks the number of requests from this address and passes it on | `web/nginx/default.conf` |
| 3 | Is the token real? Checked with identity's **public** key, without asking identity | `core/shared/security` |
| 4 | The controller reads the body. The sender comes from the token, never from the body | `TransferController` |
| 5 | A transaction starts. First the key is inserted. Already there? Return the old answer and stop | `IdempotentRequests` |
| 6 | Does Bob exist? Is the amount allowed? Is a fresh code needed? | `TransferService.send` |
| 7 | Both wallets are **locked**, the smaller id first. Only now are the status, the daily limit and the balance checked | `Ledger.lockWallets` |
| 8 | One entry, two postings: Alice +10,000, Bob −10,000. (The bank owes Alice less and Bob more, see [02-money-flow](02-money-flow.md)) | `Ledger.post` |
| 9 | The event `TransferCompleted` goes into the **outbox** table, in the same transaction | `OutboxWriter` |
| 10 | **Commit.** The database checks once more that the entry adds up to zero. Alice gets her answer, after about 5 ms | `V1__core_schema.sql` |
| 11 | Up to half a second later, the event is sent to Kafka | `OutboxRelay` |
| 12 | notification-service writes the list entries and the emails. Seen this event before? Skip | `EventsListener` |
| 13 | A job sends the emails | `EmailSender` |

Now stop the film at any line and ask: *what if the server dies here?*
- **Before 10:** nothing happened. The app tries again with the same key.
- **Between 10 and the answer:** the money has moved, and Alice does not know. She tries again with the same key and gets the
  saved answer. The money moves once.
- **Between 10 and 11:** the event is in the table. It is sent after the restart.
- **Between 12 and 13:** the email is in the table. It is sent later.

If you can tell this story without looking, you understand half of the project.

## 4. The reading path: 12 steps

### Part A – the idea
**Step 1. Where it started, and the problem.** Read [v1-review.md](v1-review.md), sections 1, 2 and 4: your version of 2025, its
flaws, and what replaced it. Then [01-problem.md](01-problem.md).
Try: find each row of the "Why this is hard" table in the app.
Question: *Alice presses Send twice because the network is slow. What are the two possible bad results?*

**Step 2. The ledger.** Read [02-money-flow.md](02-money-flow.md). Take paper and write the entries for: Alice deposits
100, sends 30 to Bob, Bob withdraws 20.
Question: *Why does a deposit make the bank's account go up by +100 and Alice's by −100, and still Alice sees 100?*

**Step 3. The map.** Read [architecture.md](architecture.md), sections 1 to 4, and
[ADR-001](adr/001-split-services-by-consistency-boundary.md).
Question: *Why are wallets and transfers in the same service, and emails in another one?*

### Part B – the heart
**Step 4. Accounts, ledger, transfers.** Read [learn/M2.md](learn/M2.md), then
[ADR-008](adr/008-double-entry-ledger-with-cached-wallet-balances.md), [009](adr/009-pessimistic-wallet-locks-in-id-order.md) and
[010](adr/010-idempotency-keys-stored-with-the-effect.md).
Open: `TransferService`, `Ledger`, `IdempotentRequests`, `V1__core_schema.sql`, and `TransferConcurrencyIntegrationTest`.
Try: [drills 2 and 7](interview/failure-drills.md).
Question: *Alice pays Bob while Bob pays Alice. Why does neither of them wait forever?*

**Step 5. Events.** Read [ADR-004](adr/004-transactional-outbox-with-polling-relay.md) and
[ADR-011](adr/011-modulith-modules-and-local-customer-projection.md).
Open: `OutboxWriter`, `OutboxRelay`, `core/customer` (the consumer).
Try: [drill 1](interview/failure-drills.md).
Question: *Why can an event arrive twice, and why does that do no harm?*

**Step 6. The bank.** Read [learn/M3.md](learn/M3.md), then [ADR-012](adr/012-signed-bank-webhooks-with-an-inbox.md) and
[013](adr/013-withdrawal-state-machine-and-payout-dispatcher.md).
Open: `WithdrawalService`, `PayoutDispatcher`, `BankWebhookController`.
Try: [drills 3, 4, 5 and 8](interview/failure-drills.md).
Question: *The bank does not answer our payment order. Why is giving the money back a mistake?*

### Part C – around the heart
**Step 7. Sign-in.** Read [learn/M1.md](learn/M1.md), sections 1, 2 and 4. It is the longest note; take two evenings
if needed. [v1-review.md](v1-review.md), section 4, shows the holes of the old app that it closes.
Open: `LoginService`, `SessionService`, `ChallengeRepository`.
Question: *Somebody knows your password. What stops them from trying all codes from 000000 to 999999?*

**Step 8. Emails, reconciliation, staff, closing an account.** Read [learn/M4.md](learn/M4.md) and
[ADR-015](adr/015-daily-reconciliation-reports-never-corrects.md), [016](adr/016-account-closure-as-a-choreographed-saga.md).
Open: `StatementMatcher` (no database, easy to read), `ClosureService`.
Try: [drill 6](interview/failure-drills.md).
Question: *Our ledger adds up perfectly and is still wrong. How is that possible?*

### Part D – running it
**Step 9. Seeing, deploying, saving.** Read [learn/M5.md](learn/M5.md) and look at the
[runbooks](runbooks/README.md).
Open: `deploy/scripts/deploy.sh`, `deploy/prometheus/alerts.yml`.
Try: [drill 9](interview/failure-drills.md), and `deploy/scripts/backup.sh && deploy/scripts/restore-drill.sh`.
Question: *A new version does not start. What happens, step by step, and what must be true about the database for it
to work?*

**Step 10. Speed.** Read [learn/scaling.md](learn/scaling.md).
Try: `deploy/scripts/load-test.sh up`, then `run target`, then `down` (about 8 minutes).
Question: *43% of the requests failed and no Java code was wrong. What was it?*

### Part E – foundations
**Step 11. Build, tests, workflow.** Read [learn/M0.md](learn/M0.md), sections 1 to 3, [test-plan.md](test-plan.md) and
[workflow.md](workflow.md).
Open: `libs/common-money/.../Money.java` and its tests.
Try: `./gradlew :libs:common-money:test`, then break `Money.plus` and see which test complains.
Question: *Why is money a `long` and not a `double`?*

**Step 12. The whole again.** Read [interview/whiteboard.md](interview/whiteboard.md). Then draw the system on paper, from
memory, and explain it to somebody, or to your phone's recorder.

### What you can skip
| Document | Read it when |
|---|---|
| [PLAN.md](../PLAN.md) | You want to see the plan before the work. It describes goals, not what exists |
| `design/Mx.md` | You want the details behind a learning note, or to see what the plan got wrong ("Changes during implementation") |
| Other `adr/` pages | You ask yourself "why not ...?" |
| [docs/README.md](README.md) | You want a short overview, or to look up what kind of document is right when two disagree |

## 5. The problems we met, and why it is built this way

The order is the order in which they came up. The last column says where the full story is.

### What was wrong with the first version
The old app (tag `v1-expense-tracker`, 2025) was a notebook for expenses. Before building on it, its code was read line by line.
These are the five to remember. **All flaws, all changes and what the new design costs: [v1-review.md](v1-review.md).**

| Problem | What could happen | What we do now | More |
|---|---|---|---|
| Money was a `double` | 0.1 + 0.2 = 0.30000000000000004. Sums drift | `long`, whole đồng, in one class `Money` | [M0](learn/M0.md) |
| The second sign-in step asked only for a username and a code | Guess the code, own any account | The code belongs to a challenge that needs the password first; 5 attempts | [M1](learn/M1.md) |
| The browser could send `"role": "ADMIN"` | Anybody becomes administrator | The server decides the role | [M1](learn/M1.md) |
| The profile answer contained the password hash and the 2FA secret | Anybody who sees one answer can sign in forever | Answers are separate classes with public fields only | [M1](learn/M1.md) |
| A picture could be an HTML file | A stranger's script runs on our page and takes the token | The type is read from the bytes, not from the name | [M1](learn/M1.md) |

### While building
| Problem | Why the obvious way fails | What we do | More |
|---|---|---|---|
| Two requests at the same moment | "Read, check, write" has a gap between check and write | Put the check into the `UPDATE ... WHERE`, or lock the row first | [ADR-007](adr/007-plain-sql-with-jdbcclient-in-identity.md), [009](adr/009-pessimistic-wallet-locks-in-id-order.md) |
| Save in Postgres **and** tell Kafka | A crash between the two loses one of them | Outbox: save the message in the same transaction, send it later | [ADR-004](adr/004-transactional-outbox-with-polling-relay.md) |
| The account of the bank itself is in every deposit | Lock it, and all deposits stand in one queue | System accounts have no stored balance and no lock | [ADR-008](adr/008-double-entry-ledger-with-cached-wallet-balances.md) |
| A timeout from the bank | It looks like "no" but may be "yes" | "Unknown" is its own answer. Ask again with the same key | [ADR-013](adr/013-withdrawal-state-machine-and-payout-dispatcher.md) |
| Sending an email while handling an event | A slow mail server blocks all events; a retry sends it twice | The email is first a row in a table | [M4](learn/M4.md) |
| Comparing one day with the bank | A booking at 23:59:59 belongs to two days | Judge one day, but read the 7 days before it too | [ADR-015](adr/015-daily-reconciliation-reports-never-corrects.md) |
| The bank pays the same withdrawal twice | "Is this line in our book?" says yes both times | Pair lines one to one; the second stays alone | [M4](learn/M4.md) |
| Deleting a user in three services | Delete the person first, and their money has no owner | The service that may say no goes first | [ADR-016](adr/016-account-closure-as-a-choreographed-saga.md) |
| Giving a free username to somebody new | People still send money to the old name | Names are never given out again | [M4](learn/M4.md) |

### Found only by running it
These are the best stories for an interview, because no amount of reading the code would have shown them.

| What was seen | The cause | The lesson |
|---|---|---|
| 502 after a service was restarted | Nginx remembered the old address of the container | Test a restart, not only a start |
| Every request had an id, and no log showed it | The log pattern did not print it | Use a tool once before you need it |
| The data was restored, and the application could not connect | The right to connect is not in a backup | Test the restore as the one who will use it |
| 43% of requests failed at 1,000 a second | Nginx opened a new connection for each, and ran out of ports | Measure; the slow part is rarely where you think |
| 36,000 emails were waiting | The job sent 50, then slept two seconds | Look at what piles up, not only at answer times |
| The application could delete its own ledger protection | It owned the tables | Try the attack instead of trusting the design |

More in [M5, section 2](learn/M5.md) and [scaling.md](learn/scaling.md).

## 6. How to see everything that was done

### The history is written to be read
```bash
# the chapters: one line per feature, oldest first
git log --reverse --first-parent --oneline v1-expense-tracker..dev

# the steps inside one chapter, with the reason for each (here: the M2 milestone)
git log --reverse --no-merges v0.2.0..v0.3.0

# one step: the reason on top, the change below
git show <commit>

# why does this line exist?
git blame <file>           # then: git show <commit>
git log -S"lockWallets" --oneline     # every commit that added or removed this word
```
In VS Code, the GitLens extension shows the same next to the code.

How to read a commit: `feat(transfer): ...` is a new ability in the module "transfer"; `fix` a repaired
fault; `test` a set of tests; `docs` only text. The text below the first line says **why**.

### Where is what written down?
| You want to know | Look at |
|---|---|
| What came with each version | [CHANGELOG.md](../CHANGELOG.md) |
| What was planned, and what is done | [README status](../README.md#status) and [PLAN.md](../PLAN.md) |
| What was built in a milestone, and why | `docs/learn/Mx.md` |
| Why this option and not another | [docs/adr](adr/README.md) |
| How it differs from the old app, file by file | [v1-review.md](v1-review.md) |
| What exists today | [architecture.md](architecture.md) |

The milestones and their tags:

| | Version | Tag | In one line |
|---|---|---|---|
| M0 | 0.1 | `v0.1.0` | Build, `Money`, Docker, CI |
| M1 | 0.2 | `v0.2.0` | Sign-in rebuilt |
| M2 | 0.3 | `v0.3.0` | Wallets, ledger, transfers |
| M3 | 0.4 | `v0.4.0` | Deposits and withdrawals |
| M4 | 0.5 | `v0.5.0` | Emails, reconciliation, staff, closing accounts |
| M5 | 0.6 | no tag yet | Alerts, deployment, backups, hardening |
| M6 | 1.0 | no tag yet | Load test, scaling, interview pack |

Compare two versions: `git diff --stat v0.4.0 v0.5.0`. Look at an old one: `git switch --detach v0.3.0`, and back with
`git switch dev`.

### Keep track from now on
After each piece of work, look at three things: `git log -5 --stat` (what changed), the top of
[CHANGELOG.md](../CHANGELOG.md) (what it means), and the changed `docs/` files. If a commit has no reason that you
understand, ask for it **before** it is merged. That is cheaper than finding out in an interview.

## 7. From understanding to an interview

| Week | Do | You are ready when |
|---|---|---|
| 1 | Steps 1 to 6 | You can tell the story of section 3 without looking |
| 2 | Steps 7 to 12 | You can draw the map from memory and give a reason for each box |
| 3 | All ten [failure drills](interview/failure-drills.md), and the questions at the end of each learning note | Your prediction was right for most of them |
| 4 and later | [Build the heart again](interview/rebuild-from-scratch.md) without looking | Your own version passes the test with 1,000 transfers |

Then practise [the whiteboard](interview/whiteboard.md) and [the attacks on each decision](interview/defend-the-decisions.md).

**Week 4 makes the difference.** Much of this code was written with AI. Reading it makes you able to
recognise it. Only writing it yourself makes you able to explain it when somebody asks a question that is not in any
document.

## 8. What is not finished, or not perfect

Know this list. Naming a weakness yourself is strong; being caught with it is not.

**Never run for real**
- The deployment on AWS: Terraform, the GitHub workflow, backups to S3, the stack for the large load test. All of it
  is written and was rehearsed on a laptop as far as that is possible. It needs an AWS account and a domain.
- The load test ran on one computer, with the test program on the same machine.

**Known limits**
- One Postgres and one Kafka broker. If the server dies, the app is down until a restore, and up to 24 hours
  of data can be lost.
- The code for a large payment is asked per payment. Ten payments just below the limit pass, until the daily
  limit stops them.
- Whoever controls your mailbox can get past the second factor, because codes can also be sent by email.
- When Redis is down, sign-in attempts are not counted. This was chosen, so that its failure does not lock everybody out.
- A wallet that many people pay at the same moment is slow, and slows down others ([scaling.md](learn/scaling.md)).
- The application starts its own migrations, so it knows the password of the table owner.
- The bank is a simulator. A real one has its own rules, contracts and a certification.
- It is a learning project. A real wallet needs a licence, identity checks and much more.
