-- What customers write down themselves (docs/design/M7.md). Notes, not money: unlike the ledger,
-- the owner may change and delete them (ADR-021).

CREATE TABLE expenses (
    id           UUID          PRIMARY KEY,
    user_id      UUID          NOT NULL,
    amount       BIGINT        NOT NULL CHECK (amount > 0),
    currency     CHAR(3)       NOT NULL CHECK (currency = 'VND'),
    category     VARCHAR(50)   NOT NULL,
    description  VARCHAR(200)  NOT NULL,
    -- The customer's calendar day, so no time and no time zone.
    spent_on     DATE          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL
);
CREATE INDEX expenses_by_user ON expenses (user_id, spent_on DESC, created_at DESC);

CREATE TABLE revenues (
    id           UUID          PRIMARY KEY,
    user_id      UUID          NOT NULL,
    amount       BIGINT        NOT NULL CHECK (amount > 0),
    currency     CHAR(3)       NOT NULL CHECK (currency = 'VND'),
    source       VARCHAR(50)   NOT NULL,
    received_on  DATE          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL
);
CREATE INDEX revenues_by_user ON revenues (user_id, received_on DESC, created_at DESC);
