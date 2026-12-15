-- identity-service M4: closing an account (docs/design/M4.md, slice 6).

-- Every consumed Kafka event, inserted in the same transaction as its effect.
CREATE TABLE processed_events (
    event_id      UUID         PRIMARY KEY,
    topic         VARCHAR(64)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL
);

-- Usernames of closed accounts are never given out again: money sent to "@alice" from memory
-- must not reach a stranger who took the name. Only a hash is kept, so the table does not list
-- former customers.
CREATE TABLE retired_usernames (
    username_hash  CHAR(64)     PRIMARY KEY,
    retired_at     TIMESTAMPTZ  NOT NULL
);
