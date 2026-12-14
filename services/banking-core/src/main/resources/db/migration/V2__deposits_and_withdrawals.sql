-- banking-core M3: money in and out through the partner bank (docs/design/M3.md).
-- Sections follow the modules that own the tables; no foreign keys cross module boundaries.

------------------------------------------------------------------------------------------
-- bank: inbox of webhooks received from the bank
------------------------------------------------------------------------------------------

-- Inserted in the same transaction as the webhook's effect, ON CONFLICT DO NOTHING: a webhook
-- the bank sends twice inserts nothing the second time and is skipped (deduplication).
CREATE TABLE bank_webhooks (
    event_id     UUID          PRIMARY KEY,
    type         VARCHAR(40)   NOT NULL,
    payload      TEXT          NOT NULL,
    received_at  TIMESTAMPTZ   NOT NULL
);

------------------------------------------------------------------------------------------
-- deposit: virtual accounts and incoming bank transfers
------------------------------------------------------------------------------------------

-- The account number at the bank that customers send money to, one per customer.
CREATE TABLE virtual_accounts (
    user_id         UUID          PRIMARY KEY,
    account_number  VARCHAR(20)   NOT NULL UNIQUE,
    bank_name       VARCHAR(100)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL
);

CREATE TABLE deposits (
    id                   UUID          PRIMARY KEY,
    -- NULL when the account number matches no customer (UNMATCHED, for reconciliation).
    user_id              UUID,
    -- The bank's id of the transfer: a second guard against booking one transfer twice.
    bank_transaction_id  UUID          NOT NULL UNIQUE,
    account_number       VARCHAR(20)   NOT NULL,
    amount               BIGINT        NOT NULL CHECK (amount > 0),
    currency             CHAR(3)       NOT NULL,
    sender_name          VARCHAR(140)  NOT NULL,
    status               VARCHAR(10)   NOT NULL CHECK (status IN ('COMPLETED', 'UNMATCHED')),
    journal_entry_id     UUID          UNIQUE,
    created_at           TIMESTAMPTZ   NOT NULL,
    CONSTRAINT deposits_completed_iff_matched CHECK ((status = 'COMPLETED') = (user_id IS NOT NULL))
);
CREATE INDEX deposits_user_idx ON deposits (user_id, created_at);

------------------------------------------------------------------------------------------
-- withdrawal: payouts from a wallet to the customer's bank account
------------------------------------------------------------------------------------------

-- State machine: REQUESTED -> SENT -> COMPLETED | FAILED (REQUESTED may also end directly in
-- COMPLETED or FAILED). Every transition is a conditional UPDATE ... WHERE status IN (...), so
-- a late or duplicate message changes nothing.
CREATE TABLE withdrawals (
    id                   UUID          PRIMARY KEY,
    user_id              UUID          NOT NULL,
    amount               BIGINT        NOT NULL CHECK (amount > 0),
    currency             CHAR(3)       NOT NULL,
    beneficiary_account  VARCHAR(20)   NOT NULL,
    beneficiary_name     VARCHAR(100)  NOT NULL,
    status               VARCHAR(10)   NOT NULL CHECK (status IN ('REQUESTED', 'SENT', 'COMPLETED', 'FAILED')),
    bank_payout_id       UUID,
    -- Dispatcher bookkeeping: how often the payout was sent, and when to try again.
    attempts             INT           NOT NULL DEFAULT 0,
    next_attempt_at      TIMESTAMPTZ   NOT NULL,
    failure_reason       VARCHAR(140),
    created_at           TIMESTAMPTZ   NOT NULL,
    updated_at           TIMESTAMPTZ   NOT NULL
);
-- The dispatcher's query: WHERE status = 'REQUESTED' AND next_attempt_at <= now.
CREATE INDEX withdrawals_due_idx ON withdrawals (next_attempt_at) WHERE status = 'REQUESTED';
-- The stuck job's query: WHERE status = 'SENT' AND updated_at < now - 10 minutes.
CREATE INDEX withdrawals_sent_idx ON withdrawals (updated_at) WHERE status = 'SENT';
CREATE INDEX withdrawals_user_idx ON withdrawals (user_id, created_at DESC);
