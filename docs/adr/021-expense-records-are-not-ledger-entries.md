# ADR-021: Expense records are not ledger entries

- **Status:** Accepted (2026-12-16)

## Context
The app started as a notebook for expenses and income. The rebuild replaced that with a wallet, and
the owner wants the notebook back as the core. Both have "transactions with an amount", so they
could share the ledger.

## Decision
1. **Own tables**, `expenses` and `revenues`, apart from `accounts` and `postings`. A record is what
   the user says happened, anywhere: cash, another bank. The ledger is what this app did with money.
2. **Own modules in banking-core**: `expense`, `revenue` and `report`, named as in v1. They use no
   other module's tables and do not need the wallet.
3. **No automatic copy** of wallet transfers into expenses. Sending money to a friend is not always
   spending, and a guess that is wrong must be corrected by hand.

## Alternatives considered
- **Records as journal entries.** One list for everything. But entries may never change, and people
  correct typos. Balances would also mix real money with notes.
- **A separate tracking service.** Independent deployments and failures. It costs another Java process
  (about 150 MB of a 1 GB server), and nothing needs to scale or fail separately yet. The modules
  keep that step possible.
- **One table with a type column.** Less code. v1 had two, and their fields differ: an expense has a
  category and a description, a revenue has a source.

## Consequences
- ✅ Tracking works without Kafka, the bank and the wallet.
- ✅ Records can be changed and deleted; the ledger keeps its guarantees.
- ⚠️ Two similar modules: a change to one often belongs in the other too.
- ⚠️ "banking-core" now also holds something that is not banking.
- ⚠️ A withdrawal or transfer that is an expense must be typed in as well.
