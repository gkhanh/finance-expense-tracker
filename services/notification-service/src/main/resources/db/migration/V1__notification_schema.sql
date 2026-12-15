-- notification-service schema (docs/design/M4.md, slice 1).
-- All timestamps come from the application clock (tests move time), never from now().

-- Where to email a user: a projection of identity-service's users (from UserRegistered).
CREATE TABLE recipients (
    user_id     UUID          PRIMARY KEY,
    username    VARCHAR(64)   NOT NULL,
    email       VARCHAR(254)  NOT NULL,
    updated_at  TIMESTAMPTZ   NOT NULL
);

-- The in-app feed. One event can notify two users (a transfer: sender and recipient), so the
-- natural key is (event, user): a redelivered event cannot create a second entry.
CREATE TABLE notifications (
    id          UUID          PRIMARY KEY,
    user_id     UUID          NOT NULL,
    event_id    UUID          NOT NULL,
    kind        VARCHAR(40)   NOT NULL,
    title       VARCHAR(140)  NOT NULL,
    body        VARCHAR(500)  NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL,
    read_at     TIMESTAMPTZ,
    CONSTRAINT notifications_one_per_event_and_user UNIQUE (event_id, user_id)
);
-- The feed query: WHERE user_id = ? AND (created_at, id) < (?, ?) ORDER BY ... DESC.
CREATE INDEX notifications_feed_idx ON notifications (user_id, created_at DESC, id DESC);
CREATE INDEX notifications_unread_idx ON notifications (user_id) WHERE read_at IS NULL;

-- Email outbox: written in the same transaction as the notification, sent later by a job.
-- No email is ever sent inside a consumer transaction (a rollback cannot unsend it).
CREATE TABLE emails (
    id               UUID          PRIMARY KEY,
    notification_id  UUID          NOT NULL UNIQUE REFERENCES notifications (id),
    user_id          UUID          NOT NULL,
    subject          VARCHAR(140)  NOT NULL,
    body             VARCHAR(2000) NOT NULL,
    status           VARCHAR(8)    NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts         INT           NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    last_error       VARCHAR(200),
    created_at       TIMESTAMPTZ   NOT NULL,
    sent_at          TIMESTAMPTZ
);
CREATE INDEX emails_due_idx ON emails (next_attempt_at) WHERE status = 'PENDING';

-- Every consumed Kafka event, inserted in the same transaction as its effect.
CREATE TABLE processed_events (
    event_id      UUID         PRIMARY KEY,
    topic         VARCHAR(64)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL
);

CREATE TABLE shedlock (
    name        VARCHAR(64)   PRIMARY KEY,
    lock_until  TIMESTAMPTZ   NOT NULL,
    locked_at   TIMESTAMPTZ   NOT NULL,
    locked_by   VARCHAR(255)  NOT NULL
);
