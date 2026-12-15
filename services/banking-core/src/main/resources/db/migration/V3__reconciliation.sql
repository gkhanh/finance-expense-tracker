-- banking-core M4: daily reconciliation with the bank's statement (docs/design/M4.md, slice 4).

-- One row per reconciled day. Running a day again replaces its row.
CREATE TABLE recon_runs (
    business_date   DATE         PRIMARY KEY,
    bank_lines      INT          NOT NULL,
    ledger_entries  INT          NOT NULL,
    -- Net movement of the day on each side.
    bank_net        BIGINT       NOT NULL,
    ledger_net      BIGINT       NOT NULL,
    differences     INT          NOT NULL,
    finished_at     TIMESTAMPTZ  NOT NULL
);

CREATE TABLE recon_issues (
    id                UUID          PRIMARY KEY,
    -- kind + the bank line or ledger entry it is about: finding it again inserts nothing.
    issue_key         VARCHAR(80)   NOT NULL UNIQUE,
    business_date     DATE          NOT NULL,
    kind              VARCHAR(20)   NOT NULL
                      CHECK (kind IN ('MISSING_IN_LEDGER', 'MISSING_AT_BANK', 'AMOUNT_MISMATCH', 'UNMATCHED_DEPOSIT')),
    bank_line_id      UUID,
    journal_entry_id  UUID,
    -- Signed like our settlement account: money in is positive, money out negative.
    bank_amount       BIGINT,
    ledger_amount     BIGINT,
    currency          CHAR(3)       NOT NULL,
    details           VARCHAR(300)  NOT NULL,
    occurred_at       TIMESTAMPTZ   NOT NULL,
    status            VARCHAR(8)    NOT NULL CHECK (status IN ('OPEN', 'RESOLVED')),
    resolution        VARCHAR(500),
    resolved_by       VARCHAR(64),
    resolved_at       TIMESTAMPTZ,
    created_at        TIMESTAMPTZ   NOT NULL,
    CONSTRAINT recon_issues_resolved_with_reason CHECK (
        (status = 'RESOLVED' AND resolution IS NOT NULL AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL)
        OR (status = 'OPEN' AND resolution IS NULL AND resolved_by IS NULL AND resolved_at IS NULL))
);
CREATE INDEX recon_issues_open_idx ON recon_issues (business_date) WHERE status = 'OPEN';

-- Reconciliation reads deposits by day, whoever they belong to.
CREATE INDEX deposits_created_idx ON deposits (created_at);
