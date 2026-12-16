# 01 – The problem

## What we are building
Finance Tracker answers one question: **where does my money go?** Users write down what they spend and
earn, and see their balance, the trend and the categories. How: [design/M7.md](design/M7.md).

The rest of this page is about the expansion, a wallet in the style of PayPal or Revolut, because that
is where the hard problems are. A customer can:

1. **Sign up and log in securely**: password plus 2FA (authenticator app or email code), or Google.
2. **Hold money** in a VND wallet.
3. **Deposit** by bank transfer: each customer gets a personal virtual account number at our
   partner bank. When money arrives there, the bank tells us and we credit the wallet.
4. **Send money** to another Finance Tracker customer instantly, by username.
5. **Withdraw** to their own bank account. This is slow and can fail: the money is reserved at
   once and settles later.
6. **See every movement** in a transaction history that always matches the balance.

Staff with the FINANCE or ADMIN role can see reconciliation issues, stuck withdrawals and the
audit log, and can freeze an account.

## Why this is hard
Moving numbers between rows is easy. Doing it so that it is **always correct, even when things
fail halfway**, is the real problem. These are the questions the design must answer:

| Failure | Wrong outcome if we are careless | Where it is solved |
|---|---|---|
| Customer double-clicks "Send" or the phone retries on a bad network | Money sent twice | Idempotency keys (M2) |
| Two transfers from the same wallet at the same moment | Balance goes negative (double spend) | Row locks and a `CHECK (balance >= 0)` constraint (M2) |
| A → B and B → A at the same moment | Deadlock; both requests hang or fail | Locking accounts in a fixed order (M2) |
| The bank times out, but actually paid | We retry and pay twice | Idempotency key on every bank call (M3) |
| The bank's webhook arrives twice, or "failed" arrives before "sent" | Wallet credited twice, or a state machine stuck in a wrong state | Dedup by event id; state machine ignores invalid transitions (M3) |
| A service crashes after saving to the DB but before publishing the event | Customer never gets the "money received" email; another service never learns about it | Transactional outbox (M1/M2) |
| A Kafka message is delivered twice | Side effect happens twice | Idempotent consumers with `processed_events` (M2/M4) |
| Someone fixes a wrong balance with an `UPDATE` | History no longer explains the balance; auditors cannot trust it | Append-only double-entry ledger with reversing entries (M2) |
| Our books and the bank's books drift apart | Nobody notices until money is missing | Daily reconciliation (M4) |
| An attacker brute-forces a 6-digit code | Account takeover | Hashed OTPs, attempt limits, rate limiting (M1) |

## Actors
- **Customer**: deposits, sends, withdraws, reads history.
- **FINANCE / ADMIN staff**: back office (reconciliation, stuck withdrawals, freezes, audit).
- **Partner bank** (simulated by `bank-simulator`): holds our real money, provides virtual
  accounts, executes payouts and notifies us by signed webhooks.

## Worked example
Alice deposits 1,000,000 ₫, sends 300,000 ₫ to Bob, and Bob withdraws 200,000 ₫.

| Step | Alice | Bob | Money we hold at the bank |
|---|---|---|---|
| Alice's deposit arrives | 1,000,000 | 0 | 1,000,000 |
| Alice → Bob 300,000 | 700,000 | 300,000 | 1,000,000 (nothing left the bank) |
| Bob withdraws 200,000 (requested) | 700,000 | 100,000 | 1,000,000 (200,000 reserved "in transit") |
| The bank confirms the payout | 700,000 | 100,000 | 800,000 |

Check: the customers' balances (700,000 + 100,000 = 800,000) equal the money we hold at the bank
(800,000). This equation must hold at every moment. Proving it continuously is the
reconciliation job's purpose.

If the payout had **failed** instead, a reversing entry would return the 200,000 to Bob
(Bob = 300,000), and customers would hold 1,000,000 against 1,000,000 at the bank.

## Out of scope (for now)
Card payments, multi-currency and FX, fees, KYC document checks, interest, savings goals.
The data model leaves room for each (`currency` column, multi-leg journal entries).
