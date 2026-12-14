# 02 – Money flow and the double-entry ledger

## Real money vs. book entries
```mermaid
flowchart LR
    CB[Customer's bank account] -->|deposit: real money| PB[(Our account at the partner bank)]
    PB -->|withdrawal: real money| CB
    PB -. "book entry only: credit the wallet" .-> W1[Alice's wallet]
    W1 -. "P2P transfer: book entry only" .-> W2[Bob's wallet]
```
- **Solid arrows** move real money between banks. Only deposits and withdrawals do that.
- **Dotted arrows** only change rows in our database. A P2P transfer between two Finance Tracker
  customers never touches the partner bank: the total we owe customers stays the same; only who
  we owe it to changes.

## Double-entry bookkeeping in one paragraph
Every movement is written as a **journal entry** with two or more **postings**. Each posting
adds a signed amount to one **account**. The postings of an entry always **sum to zero**: money
is never created or destroyed, only moved. We use the convention *debit = positive,
credit = negative*. Because every entry is balanced, the sum of all postings ever written is
zero. If it is not, there is a bug, and the ledger shows exactly which entry is wrong.

## Ledger accounts
| Account | Type | Meaning |
|---|---|---|
| `customer_wallet:{userId}` | Liability | Money we owe the customer. Its balance is what they see in the app. |
| `bank_settlement` | Asset | Our real money at the partner bank. |
| `withdrawals_in_transit` | Liability | Money taken from wallets for withdrawals the bank has not settled yet. |

Liability balances are naturally credit (negative). To keep the app simple, a wallet's
*displayed* balance is the negated sum of its postings. The stored `accounts.balance` column
caches that displayed value, and the integration tests prove that cache equals the ledger sum.

## The entries (amounts in ₫)
**Deposit received** (the bank webhook says 1,000,000 arrived for Alice):

| Account | Posting |
|---|---|
| `bank_settlement` | +1,000,000 (debit: the asset grows) |
| `customer_wallet:alice` | −1,000,000 (credit: we owe Alice more) |
| **Sum** | **0** |

**P2P transfer** (Alice sends Bob 300,000):

| Account | Posting |
|---|---|
| `customer_wallet:alice` | +300,000 (debit: we owe Alice less) |
| `customer_wallet:bob` | −300,000 (credit: we owe Bob more) |
| **Sum** | **0** |

**Withdrawal requested** (Bob withdraws 200,000; the money is reserved):

| Account | Posting |
|---|---|
| `customer_wallet:bob` | +200,000 |
| `withdrawals_in_transit` | −200,000 |

**Withdrawal settled** (the bank confirms the payout):

| Account | Posting |
|---|---|
| `withdrawals_in_transit` | +200,000 |
| `bank_settlement` | −200,000 (the real money left our bank account) |

**Withdrawal failed**: a *reversing entry* that mirrors "requested". Nothing is updated or deleted.

| Account | Posting |
|---|---|
| `withdrawals_in_transit` | +200,000 |
| `customer_wallet:bob` | −200,000 (Bob gets the money back) |

## Lifecycle of a withdrawal
```mermaid
stateDiagram-v2
    [*] --> REQUESTED: customer asks (money reserved)
    REQUESTED --> SENT: payout call accepted by bank
    SENT --> COMPLETED: webhook payout.settled
    SENT --> FAILED: webhook payout.failed (reversing entry)
    REQUESTED --> FAILED: bank rejects the request
    COMPLETED --> [*]
    FAILED --> [*]
```
Webhooks can arrive twice or out of order. A transition that is not allowed from the current
state (for example `settled` after `FAILED`) is recorded and ignored, never applied.

## Invariants the tests check
1. The postings of every journal entry sum to 0.
2. For every account, the cached balance equals the (negated) sum of its postings.
3. No customer balance is ever negative.
4. `sum(customer wallets) + withdrawals_in_transit = bank_settlement` (our books balance).
5. After reconciliation: `bank_settlement` equals the balance on the partner bank's statement.
