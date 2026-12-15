# Whiteboard: "Design a wallet app like PayPal"

Practise with a pen and a clock. Do not learn the text by heart: learn the **order**, and why each step
follows from the one before.

## The 2-minute version
> It is a wallet in đồng: you deposit by bank transfer, send money to other customers and withdraw to your bank.
> The hard part is not load, it is being right when something fails halfway.
>
> Everything that must change together with money is in one service with one Postgres: wallets, a
> double-entry ledger, transfers, withdrawals. So a transfer is one database transaction. Sign-in and
> notifications are separate services, because a login storm or a dead mail server must not stop payments. They
> learn about things through Kafka.
>
> Three ideas carry the rest. Every write has an idempotency key, so a retry never pays twice. Events are
> saved in the same transaction as the money and sent afterwards, so none gets lost. And every night the ledger
> is compared with the bank's own statement, because a consistent ledger can still be wrong.

## The 45-minute version

### 0–5: ask before you draw
| Ask | Our answer |
|---|---|
| What can users do? | Deposit, send, withdraw, see the history |
| How many? | 50,000 users, 2,000 at once, 1,000 reads and 100 transfers a second with 10x reserve |
| May a balance be wrong for a second? | No. An email may be late |
| Who holds the real money? | A partner bank with an API that can time out |

Then say: "100 transfers a second fit in one Postgres. So I optimise for being correct, not for scale."
(Measured on a laptop: about 2,000 a second. See [scaling.md](../learn/scaling.md).)

### 5–12: the boxes
```
Browser ─► Nginx ─┬─► identity-service ──► Postgres identity,  Redis (limits)
                  ├─► banking-core ──────► Postgres core  ◄──► bank (HTTP out, signed webhooks in)
                  └─► notification ──────► Postgres notification ─► mail server
        identity ──► Kafka ──► core, notification          core ──► Kafka ──► notification, identity
```
For each box, name the **reason it is separate**: credentials and CPU-heavy hashing; money that must be atomic; email that
may fail. A box without a reason belongs into another box.

### 12–22: one transfer, slowly
Draw the tables `accounts`, `journal_entries`, `postings`, `idempotency_keys`, `outbox`. Then:
1. Insert the idempotency key. Conflict? Return the stored answer.
2. Lock both wallets, **smaller id first**.
3. Check status, daily limit and balance, after the lock.
4. Write one entry with two postings that sum to zero. Update both balances.
5. Write the event into the outbox. Commit.

"What if it crashes after step 4?" Nothing happened: it is one transaction. "And after the commit, before the
answer?" The client tries again with the same key and gets the stored answer.

### 22–32: money leaves the system
This is the part where two systems cannot share a transaction. Draw the states:
`REQUESTED → SENT → COMPLETED | FAILED`.
1. Reserve: wallet → in transit. Commit.
2. Claim the row, commit, **then** call the bank, with key = withdrawal id.
3. Timeout? We do not know. Never refund; ask again with the same key.
4. The webhook finishes it: `UPDATE ... WHERE status IN ('REQUESTED','SENT')`. One update wins.

### 32–38: how do you know it works?
Database rules, idempotent consumers, reconciliation, alerts, a restore that is rehearsed. If there is time, draw
the reconciliation: bank lines on the left, ledger entries on the right, pair them one to one.

### 38–45: scale, and what you would change
| Pressure | First step | Later |
|---|---|---|
| Many reads | Read replica for the history | Cache the balance? No: it must be right |
| Many transfers | Bigger Postgres | Partition the ledger by month, then split customers over several databases |
| One wallet that everybody pays | Accept it, up to a few hundred a second | Split the wallet into several rows, collect in batches |
| More instances | Already stateless | A balancer in front |

Splitting customers over databases brings back the problem we avoided: a transfer between two of them needs a saga.
Say that you know this, and that you would do it last.
