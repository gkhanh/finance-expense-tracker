# Scaling: what was measured, what broke, what would come next

**Measured on one computer on 2026-12-15**: Intel Core Ultra 7 265KF (20 cores), Docker Desktop, 25 GB for Docker, each Java service
limited to 512 or 768 MB. The test program k6 ran on the same machine. One run per row, so differences
below about 15% mean nothing. **Not measured on AWS.** The numbers show where the limits are, not what a
server in a data centre can do.

Repeat it: `deploy/scripts/load-test.sh up`, `run target`, `down`.

## 1. Does it reach the goal?
The goal (PLAN.md): 2,000 customers at once, about 1,000 reads and 100 transfers a second, 95% of writes under 300 ms.

2,000 simulated customers, each with their own sign-in and address, look at balance and history every 3 to 5
seconds and send money every fifth time. Five sign-ins a second run beside them.

| | Half are faster than | 95% are faster than | 99% |
|---|---|---|---|
| Balance | 1.1 ms | 2.1 ms | 5.0 ms |
| History | 1.4 ms | 2.8 ms | 5.9 ms |
| Transfer | 5.7 ms | 9.9 ms | 26 ms |
| Password step of sign-in | 47 ms | 62 ms | 111 ms |

239,903 requests, **0 failed**, about 1,100 a second at the top. After every run the ledger checks ran over all entries: no problem.

## 2. What broke on the way
### 43% of the requests failed, and no Java code was wrong
The first run looked healthy for 50 seconds. Then, at about 470 requests a second to banking-core, nearly every
answer was a 502 after 3 ms. The log of Nginx: `connect() failed (99: Address not available)`.

Nginx opened a new connection to the service for every request. After a connection closes, its port stays
reserved for 60 seconds. There are about 28,000 ports: 28,000 / 60 s ≈ 470 a second.

**Fix:** keep connections open and use them again (`keepalive` in an `upstream` block). Two details matter:
- The name of the service must still be looked up again, or a restarted container is not found (a fault we had
  in M3). `server ... resolve` does both.
- Nginx closes idle connections after 15 s, before Tomcat does after 20 s. The other way round, Nginx would sometimes
  send a request into a connection that is just being closed.

### 36,000 emails were waiting
All answers were fast, and behind them a queue grew. The email job sent 50, then slept for two seconds: 25 a
second, however fast the mail server is. The goal needs 200.

**Fix:** go on until nothing is due, ten at a time. Now about 1,600 a second with the local mail server. A real provider has its
own limit, often far lower. The change also closed a hole: 50 emails one after the other against a server that
times out take longer than the lock of the job, so a second instance would have started beside it.

**Lesson:** answer times do not show this. Look at everything that can pile up. The alert `EmailsDelayed` would
have told us.

## 3. Where is the limit?
Only transfers, more every 30 seconds. The test sends at a fixed rate, no matter how slow the answers are. A test
that waits for answers slows down together with the system and hides the problem ("coordinated omission").

| Setup | Result |
|---|---|
| Up to 1,500 a second | 95% under 9 ms |
| 2,000 a second and more, 20 database connections | Answers take about a second. About 1,600 to 1,800 a second get through |
| The same with 40 connections | 1,790 a second |
| The same with 80 connections | 1,930 a second |
| Two instances of banking-core | 1,450 a second: **not faster** |
| Everybody pays **one** wallet | About 210 a second |

Above the limit customers wait, but **nothing fails and nothing is booked wrongly**. That is the right way to be overloaded.

### What holds it back
1. **Postgres has to write.** Each commit waits until its log is on the disk. A second application server only
   brings more work to the same disk. That is why it does not help here.
2. **The pool.** Connections needed = transfers a second × time each one holds a connection. 100 × 5 ms = half a
   connection: at our goal, 20 are more than plenty. At 2,000 a second with 10 ms they are all busy. So the setting
   stays at 20. Each connection costs memory in Postgres, and several instances share its limit.
3. **The event relay.** One instance sends events, one batch after another, about 850 a second while the machine is
   overloaded. Above that, events wait (51 s at the worst point) and leave afterwards. Order per customer is
   the reason for doing it alone.

### The popular wallet
If 1,500 people pay one shop, each payment waits for the lock on the shop's row: 4 to 5 ms each, one after the other,
so a little more than 200 a second. Worse: while they wait, they hold all 20 connections, so customers who have
nothing to do with the shop wait too. Nothing in this project solves that. The known ways, cheapest first:

| Way | Price |
|---|---|
| Limit how many payments to one wallet run at once, refuse the others quickly | Some customers must try again |
| Do not update the shop's balance at once. Collect the incoming payments and add them up every second | The shop sees its money later |
| Split the shop's wallet into 10 rows, choose one at random | Paying out must collect them first |

For customers, the first is enough. The other two are for merchant accounts, which this app does not have.

## 4. One instance dies
Two instances of each service, 1,000 requests a second, `docker kill` for one banking-core in the middle:
**0 of 239,501 requests failed.** 15 connections broke, and Nginx repeated these reads on the other instance.

Honest limit: Nginx repeats only reads. A transfer that is running at that moment would end as a 502. The app then
shows an error, the customer presses Send again, and the idempotency key decides whether money still has to move.

This works because the services keep nothing in memory that matters: sessions are tokens, limits are in Redis, jobs take a
lock in the database, events are in the outbox. Only the avatars were on the local disk; with several
servers they are in S3.

## 5. On AWS
`deploy/terraform/scale-test` describes a stack for one afternoon: a load balancer, 2 to 4 application servers, RDS
Postgres, one server for Kafka and Redis, one for k6. How to run it: [runbook](../runbooks/scale-test.md). **It has never been
applied.** What was rehearsed locally: the same containers on separate networks, a database administrator without
superuser rights as on RDS, two application servers starting at the same second, customers created on one
and paying on the other.

Expect, and then check:
- **Every commit is slower.** The disk is in the network, and with a standby in another zone each commit waits for both.
- **Fewer transfers a second per wallet**, for the same reason: the lock is held longer.
- Sign-in needs the most CPU and scales best with more servers.

## 6. Ten times, a hundred times
| Load | First thing to break | What to do |
|---|---|---|
| **Goal**: 100 transfers, 1,000 reads a second | Nothing | One server is enough. More servers are for failures, not for speed |
| **10×**: 1,000 and 10,000 | Reads, then history tables with hundreds of millions of rows | A read replica for the history. Split `postings` by month. Larger Postgres. Balance checks stay on the main database |
| **100×**: 10,000 and 100,000 | The one Postgres that writes | Split customers over several databases. Transfers inside one stay simple. Between two they need a saga with a clearing account in between, which is what we avoided until here |

Most systems never reach the third row. Building for it at the start would have cost the simple, safe transaction that the
whole project rests on.
