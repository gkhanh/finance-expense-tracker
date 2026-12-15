# Rebuild it from scratch

The best proof that you understand a system is building it again. You do not need all of it: stages 1 to 4 are
the heart and fit into a few weekends.

**Rules.** Empty folder. No copying from this repository. Write the test first. When you are stuck for more than
half an hour, read the matching note, close it, and go on. Compare with the original only **after** a stage works, and write
down every difference: either yours is better, or you learn something.

| Stage | Build | It is done when | Help |
|---|---|---|---|
| 1. Money | A `Money` type: `long`, currency, no silent overflow | A test with random numbers finds nothing | [M0, part 6](../learn/M0.md) |
| 2. Ledger | Tables `accounts`, `journal_entries`, `postings`; triggers against changes; the sum is checked at commit | Raw SQL cannot break a rule | [M2, part 5, steps 1 to 3](../learn/M2.md) |
| 3. Transfer | Lock in id order, check, book. One endpoint, no sign-in: the sender is in a header | 1,000 random transfers in 32 threads keep the total, nothing is below zero, nothing hangs | [M2, part 5, steps 5 to 7](../learn/M2.md) |
| 4. Idempotency | The key in the same transaction | 8 equal requests at once: one transfer, eight equal answers | [ADR-010](../adr/010-idempotency-keys-stored-with-the-effect.md) |
| 5. Events | Outbox, relay, a consumer that writes a table | Stop Kafka, transfer, start it: the event arrives. Send it twice: one row | [ADR-004](../adr/004-transactional-outbox-with-polling-relay.md) |
| 6. A bank | A second small application: payouts with a key, answers late or not at all, signed webhooks | A timeout after the bank paid does not pay twice | [M3, part 5](../learn/M3.md) |
| 7. Withdrawal | Reserve, send, finish with a conditional update | Every row of the failure table in M3 has a test | [M3, part 3](../learn/M3.md) |
| 8. Sign-in | Password, challenge, code, RS256 token, rotating refresh token | The sixth guess fails, also when ten come at once | [M1, part 6](../learn/M1.md) |
| 9. Reconciliation | A pure function: two lists in, differences out. Then the job | Missing, double, wrong amount, around midnight | [M4, part 5](../learn/M4.md) |
| 10. Operations | One log id everywhere, one alert, a deployment that goes back, a restore that is checked | A broken version leaves the old one running | [M5, part 5](../learn/M5.md) |
| 11. Load | One k6 scenario, then climb until it breaks | You can say **what** broke first and prove it | [scaling.md](../learn/scaling.md) |

## Smaller: three evenings
If you have little time, do stages 2, 3 and 4 in plain Java with JDBC and one Postgres container, without Spring. About 300
lines. This covers the questions that come up in nearly every interview about payments: transactions, locks, deadlocks, idempotency.

## Change one thing
After a stage works, change the rules and see what happens. This shows more than the building itself:
- Lock in the order sender, recipient. How long until the first deadlock?
- Remove the lock and rely on `CHECK (balance >= 0)`. Which test fails, and is money lost?
- Save the idempotency key **after** the transfer, in its own transaction. Stop the program between the two.
- Treat a timeout as a failure. Find the test that shows the bank paying for it.
- Use `double`. How many transfers until the total is wrong?
