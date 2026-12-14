-- banking-core schema (M2). Sections follow the Spring Modulith modules that own the tables.
-- No foreign keys cross module boundaries, so a module can later move to its own database.
-- All timestamps come from the application clock (tests move time), never from now().

------------------------------------------------------------------------------------------
-- ledger: accounts, journal entries, postings
------------------------------------------------------------------------------------------

-- Sign convention: debit = positive, credit = negative; the postings of an entry sum to 0.
-- A wallet is a liability (money we owe the customer), so its displayed balance is the
-- negated sum of its postings. `balance` caches that value, for wallets only.
CREATE TABLE accounts (
    id          UUID         PRIMARY KEY,
    owner_id    UUID,
    type        VARCHAR(32)  NOT NULL
                CHECK (type IN ('CUSTOMER_WALLET', 'BANK_SETTLEMENT', 'WITHDRAWALS_IN_TRANSIT')),
    currency    CHAR(3)      NOT NULL CHECK (currency = 'VND'),
    balance     BIGINT,
    status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL,
    -- Only wallets have an owner.
    CONSTRAINT accounts_owner_matches_type CHECK ((type = 'CUSTOMER_WALLET') = (owner_id IS NOT NULL)),
    -- Only wallets cache a balance. System accounts take part in every deposit and withdrawal;
    -- locking one row for all of them would serialise the bank (the "hot account" problem).
    CONSTRAINT accounts_balance_cached_for_wallets CHECK ((type = 'CUSTOMER_WALLET') = (balance IS NOT NULL)),
    -- The last line of defence against overdrafts, whatever the code does.
    CONSTRAINT accounts_balance_not_negative CHECK (balance >= 0),
    -- Target of the postings (account, currency) foreign key.
    CONSTRAINT accounts_id_currency_key UNIQUE (id, currency)
);
-- One wallet per customer and currency: opening a wallet twice is harmless.
CREATE UNIQUE INDEX accounts_one_wallet_per_owner ON accounts (owner_id, type, currency) WHERE owner_id IS NOT NULL;
-- One system account per type and currency.
CREATE UNIQUE INDEX accounts_one_system_account ON accounts (type, currency) WHERE owner_id IS NULL;

INSERT INTO accounts (id, owner_id, type, currency, balance, created_at) VALUES
    (gen_random_uuid(), NULL, 'BANK_SETTLEMENT', 'VND', NULL, now()),
    (gen_random_uuid(), NULL, 'WITHDRAWALS_IN_TRANSIT', 'VND', NULL, now());

CREATE TABLE journal_entries (
    id            UUID         PRIMARY KEY,
    type          VARCHAR(32)  NOT NULL,
    -- The business event this entry records (a transfer id, a deposit id, ...).
    reference_id  UUID         NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    -- One entry per business event: a second guard against double posting.
    CONSTRAINT journal_entries_one_per_event UNIQUE (type, reference_id)
);

CREATE TABLE postings (
    id             UUID          PRIMARY KEY,
    entry_id       UUID          NOT NULL REFERENCES journal_entries (id),
    account_id     UUID          NOT NULL,
    amount         BIGINT        NOT NULL CHECK (amount <> 0),
    currency       CHAR(3)       NOT NULL,
    -- Wallet balance right after this posting (a statement's running balance); NULL for
    -- system accounts, which have no cached balance.
    balance_after  BIGINT,
    -- Statement text, fixed at posting time like a bank statement line.
    description    VARCHAR(140)  NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL,
    -- A posting is always in its account's currency.
    CONSTRAINT postings_account_currency_fk FOREIGN KEY (account_id, currency) REFERENCES accounts (id, currency)
);
CREATE INDEX postings_entry_idx ON postings (entry_id);
-- Serves the history query: WHERE account_id = ? AND (created_at, id) < (?, ?) ORDER BY ... DESC.
CREATE INDEX postings_account_history_idx ON postings (account_id, created_at DESC, id DESC);

-- Append-only: history is never edited. Corrections are new, reversing entries.
CREATE FUNCTION ledger_is_append_only() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'the ledger is append-only: % on % is not allowed', TG_OP, TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER journal_entries_append_only BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_is_append_only();
CREATE TRIGGER journal_entries_no_truncate BEFORE TRUNCATE ON journal_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_is_append_only();
CREATE TRIGGER postings_append_only BEFORE UPDATE OR DELETE ON postings
    FOR EACH ROW EXECUTE FUNCTION ledger_is_append_only();
CREATE TRIGGER postings_no_truncate BEFORE TRUNCATE ON postings
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_is_append_only();

-- Balanced entries, checked at COMMIT (deferred): while an entry is being written its postings
-- do not sum to 0 yet; when the transaction ends they must, or the whole transaction fails.
CREATE FUNCTION ledger_check_entry(entry UUID) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    total NUMERIC;  -- SUM(BIGINT) is NUMERIC: it cannot overflow
    legs  INTEGER;
BEGIN
    SELECT COALESCE(SUM(amount), 0), COUNT(*) INTO total, legs FROM postings WHERE entry_id = entry;
    IF legs < 2 OR total <> 0 THEN
        RAISE EXCEPTION 'journal entry % is not balanced: % postings, sum %', entry, legs, total;
    END IF;
END;
$$;

CREATE FUNCTION ledger_check_new_entry() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM ledger_check_entry(NEW.id);
    RETURN NULL;
END;
$$;

CREATE FUNCTION ledger_check_new_posting() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM ledger_check_entry(NEW.entry_id);
    RETURN NULL;
END;
$$;

-- An entry with no postings, and a posting added to an old entry, are both caught.
CREATE CONSTRAINT TRIGGER journal_entries_balanced AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger_check_new_entry();
CREATE CONSTRAINT TRIGGER postings_balanced AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger_check_new_posting();

------------------------------------------------------------------------------------------
-- customer: local projection of identity-service users (from identity.events)
------------------------------------------------------------------------------------------

-- Only what banking needs (data minimisation): no email, no password, nothing secret.
CREATE TABLE customers (
    user_id        UUID         PRIMARY KEY,
    username       VARCHAR(64)  NOT NULL,
    registered_at  TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL
);
CREATE UNIQUE INDEX customers_username_key ON customers (lower(username));

------------------------------------------------------------------------------------------
-- transfer: P2P transfers between customers
------------------------------------------------------------------------------------------

CREATE TABLE transfers (
    id                UUID          PRIMARY KEY,
    sender_id         UUID          NOT NULL,
    recipient_id      UUID          NOT NULL,
    amount            BIGINT        NOT NULL CHECK (amount > 0),
    currency          CHAR(3)       NOT NULL,
    note              VARCHAR(140),
    journal_entry_id  UUID          NOT NULL UNIQUE,
    created_at        TIMESTAMPTZ   NOT NULL,
    CONSTRAINT transfers_not_to_self CHECK (sender_id <> recipient_id)
);
-- Daily outgoing limit: SUM(amount) WHERE sender_id = ? AND created_at >= start of day.
CREATE INDEX transfers_sender_idx ON transfers (sender_id, created_at);
CREATE INDEX transfers_recipient_idx ON transfers (recipient_id, created_at);

------------------------------------------------------------------------------------------
-- shared: idempotency keys, processed events, outbox, scheduler locks
------------------------------------------------------------------------------------------

-- The response of every successful write, stored in the same transaction as its effect.
CREATE TABLE idempotency_keys (
    user_id          UUID         NOT NULL,
    idem_key         VARCHAR(64)  NOT NULL,
    request_hash     CHAR(64)     NOT NULL,
    response_status  INTEGER,
    response_body    TEXT,
    created_at       TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (user_id, idem_key)
);
CREATE INDEX idempotency_keys_created_idx ON idempotency_keys (created_at);

-- Every consumed Kafka event, inserted in the same transaction as its effect.
CREATE TABLE processed_events (
    event_id      UUID         PRIMARY KEY,
    topic         VARCHAR(64)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL
);

-- Transactional outbox (ADR-004), same layout as identity-service.
CREATE TABLE outbox (
    id            UUID         PRIMARY KEY,
    topic         VARCHAR(64)  NOT NULL,
    message_key   VARCHAR(64)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    payload       TEXT         NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    published_at  TIMESTAMPTZ
);
CREATE INDEX outbox_unpublished_idx ON outbox (created_at) WHERE published_at IS NULL;

CREATE TABLE shedlock (
    name        VARCHAR(64)   PRIMARY KEY,
    lock_until  TIMESTAMPTZ   NOT NULL,
    locked_at   TIMESTAMPTZ   NOT NULL,
    locked_by   VARCHAR(255)  NOT NULL
);
