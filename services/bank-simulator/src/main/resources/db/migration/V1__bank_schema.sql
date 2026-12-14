-- bank-simulator: the partner bank's own books, as far as Finance Tracker can see them.

-- One account number per Finance Tracker customer. Money sent to it lands in Finance Tracker's
-- account at this bank, and the bank tells Finance Tracker whose it was (deposit.received).
CREATE TABLE virtual_accounts (
    account_number  VARCHAR(20)   PRIMARY KEY,
    customer_ref    VARCHAR(64)   NOT NULL UNIQUE,
    created_at      TIMESTAMPTZ   NOT NULL
);

-- Finance Tracker's account statement at the bank: what reconciliation (M4) compares against.
CREATE TABLE statement_lines (
    id             UUID          PRIMARY KEY,
    direction      VARCHAR(6)    NOT NULL CHECK (direction IN ('CREDIT', 'DEBIT')),
    amount         BIGINT        NOT NULL CHECK (amount > 0),
    currency       CHAR(3)       NOT NULL,
    counterparty   VARCHAR(140)  NOT NULL,
    -- deposit: the virtual account number; payout: the payout reference (withdrawal id).
    reference      VARCHAR(64)   NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL
);
CREATE INDEX statement_lines_time_idx ON statement_lines (created_at);

-- Payouts requested by Finance Tracker. The idempotency key makes a retried request return the
-- payout that already exists instead of paying twice.
CREATE TABLE payouts (
    id                   UUID          PRIMARY KEY,
    idem_key             VARCHAR(64)   NOT NULL UNIQUE,
    request_hash         CHAR(64)      NOT NULL,
    amount               BIGINT        NOT NULL CHECK (amount > 0),
    currency             CHAR(3)       NOT NULL,
    beneficiary_account  VARCHAR(20)   NOT NULL,
    beneficiary_name     VARCHAR(100)  NOT NULL,
    reference            VARCHAR(64)   NOT NULL,
    status               VARCHAR(8)    NOT NULL CHECK (status IN ('PENDING', 'SETTLED', 'FAILED')),
    failure_reason       VARCHAR(140),
    settle_at            TIMESTAMPTZ   NOT NULL,
    created_at           TIMESTAMPTZ   NOT NULL,
    updated_at           TIMESTAMPTZ   NOT NULL
);
CREATE INDEX payouts_pending_idx ON payouts (settle_at) WHERE status = 'PENDING';
CREATE INDEX payouts_reference_idx ON payouts (reference);

-- Webhooks to deliver, retried with backoff until Finance Tracker answers 2xx.
CREATE TABLE webhooks (
    event_id         UUID          PRIMARY KEY,
    type             VARCHAR(40)   NOT NULL,
    payload          TEXT          NOT NULL,
    attempts         INT           NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    delivered_at     TIMESTAMPTZ,
    last_error       VARCHAR(200),
    created_at       TIMESTAMPTZ   NOT NULL
);
CREATE INDEX webhooks_due_idx ON webhooks (next_attempt_at) WHERE delivered_at IS NULL;
