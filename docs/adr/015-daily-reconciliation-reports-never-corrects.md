# ADR-015: Daily reconciliation over a moving window, which reports and never corrects

- **Status:** Accepted (2026-12-15)

## Context
Idempotency keys, the inbox and the state machine stop the failures we thought of. The bank is
another company's system, so there will be others. Two independent books describe the same money:
the bank's statement and our `BANK_SETTLEMENT` account. Comparing them finds what nobody expected.

## Decision
1. **Compare movement by movement, not totals.** The key is the bank's transaction id for deposits
   and the withdrawal id for payouts. Two errors that cancel out in a total still show.
2. **Match one to one.** A second bank line for one entry is left over: that is a double payout.
3. **Judge day D, but look at D−7 to D+1.** Both sides book the same money at different times: a
   transfer at 23:59:59 reaches us after midnight, and a webhook can be days late.
4. **An issue's identity comes from its content** (kind + movement), so running a day again adds
   nothing and closes the issues that match by now. The nightly job covers the last two days.
5. **Only report.** A person decides. A correction is a new ledger entry.

## Alternatives considered
- **Compare daily totals.** One query and one number. Says that something is wrong, not what.
- **Compare exactly one calendar day.** Simplest rule, and the first draft (with one day of
  margin). A booking three days late would then be reported twice: as missing in the ledger on
  the bank's day and as missing at the bank on ours.
- **Correct automatically.** Tempting for a lost webhook. But the same code would also "correct" a
  forged or wrong statement line, and a bug here would create money. Reading is safe, writing is not.
- **Match in SQL (`FULL JOIN`).** The statement is not in our database and one-to-one matching of
  duplicates is awkward in SQL. A plain Java class is easy to test without a database.

## Consequences
- ✅ A lost webhook, a double payout and a wrong amount each become one issue staff can see.
- ⚠️ A problem is found the next night, not at once. Alerts (M5) cover the urgent cases.
- ⚠️ Movements of 8 days are held in memory. At the plan's volume that is fine; a larger bank
  would stage the statement in a table.
- ⚠️ A booking more than 7 days late appears as two issues that a person closes.
