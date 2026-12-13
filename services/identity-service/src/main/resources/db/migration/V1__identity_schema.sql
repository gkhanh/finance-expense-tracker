-- identity-service schema, version 1.
-- Constraints live in the database as the last line of defence: even buggy code cannot
-- create two users with the same email or a user with an invented role.

CREATE TABLE users (
    id                  UUID         PRIMARY KEY,
    username            VARCHAR(32)  NOT NULL,
    email               VARCHAR(254) NOT NULL,
    -- bcrypt hash; NULL for accounts that only ever signed in with Google.
    password_hash       VARCHAR(100),
    role                VARCHAR(16)  NOT NULL DEFAULT 'CUSTOMER'
                        CHECK (role IN ('CUSTOMER', 'FINANCE', 'ADMIN')),
    status              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE'
                        CHECK (status IN ('ACTIVE', 'LOCKED', 'CLOSED')),
    -- TOTP secret encrypted with AES-GCM (key outside the database). NULL until enrolment starts.
    totp_secret_enc     VARCHAR(255),
    totp_enabled        BOOLEAN      NOT NULL DEFAULT FALSE,
    -- Last accepted TOTP time step (30 s windows since epoch), to reject code replays.
    totp_last_step      BIGINT       NOT NULL DEFAULT 0,
    avatar_key          VARCHAR(64),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0
);

-- Case-insensitive uniqueness: "Alice@x.com" and "alice@x.com" are the same person.
CREATE UNIQUE INDEX users_username_uk ON users (lower(username));
CREATE UNIQUE INDEX users_email_uk ON users (lower(email));

-- Links to external identity providers (Google). One provider account maps to one user.
CREATE TABLE oauth_identities (
    provider    VARCHAR(16)  NOT NULL,
    subject     VARCHAR(255) NOT NULL,
    user_id     UUID         NOT NULL REFERENCES users (id),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (provider, subject)
);

-- A challenge is a short-lived, single-use step a user must complete: 2FA after the password,
-- or a password reset. The client only ever holds the random id; codes are bound to it.
CREATE TABLE auth_challenges (
    id              UUID         PRIMARY KEY,
    user_id         UUID         NOT NULL REFERENCES users (id),
    purpose         VARCHAR(24)  NOT NULL CHECK (purpose IN ('LOGIN', 'PASSWORD_RESET')),
    -- HMAC-SHA256 of the emailed code with a server-side pepper; NULL until a code is sent.
    otp_hash        CHAR(64),
    otp_sends       INT          NOT NULL DEFAULT 0,
    attempts        INT          NOT NULL DEFAULT 0,
    max_attempts    INT          NOT NULL DEFAULT 5,
    expires_at      TIMESTAMPTZ  NOT NULL,
    consumed_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX auth_challenges_user_idx ON auth_challenges (user_id);

-- Refresh tokens: only the SHA-256 of the random token is stored. All tokens created from
-- one login share a family; reusing a rotated token revokes the whole family.
CREATE TABLE refresh_tokens (
    id                  UUID         PRIMARY KEY,
    user_id             UUID         NOT NULL REFERENCES users (id),
    family_id           UUID         NOT NULL,
    token_hash          CHAR(64)     NOT NULL UNIQUE,
    -- When the user last proved a second factor; copied into access tokens as "mfa_at".
    mfa_authenticated_at TIMESTAMPTZ NOT NULL,
    expires_at          TIMESTAMPTZ  NOT NULL,
    rotated_at          TIMESTAMPTZ,
    revoked_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX refresh_tokens_family_idx ON refresh_tokens (family_id);
CREATE INDEX refresh_tokens_user_idx ON refresh_tokens (user_id);

-- Security-relevant events, for investigations and the back office (M4).
CREATE TABLE audit_log (
    id          BIGSERIAL    PRIMARY KEY,
    user_id     UUID,
    event       VARCHAR(48)  NOT NULL,
    ip          VARCHAR(64),
    details     VARCHAR(500),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX audit_log_user_idx ON audit_log (user_id, created_at);

-- Transactional outbox: rows are inserted in the same transaction as the business change and
-- published to Kafka afterwards by the relay. id is the event id consumers deduplicate on.
CREATE TABLE outbox (
    id              UUID         PRIMARY KEY,
    topic           VARCHAR(64)  NOT NULL,
    message_key     VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(64)  NOT NULL,
    payload         TEXT         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);
-- Partial index: the relay only ever looks for unpublished rows, which stay few.
CREATE INDEX outbox_unpublished_idx ON outbox (created_at) WHERE published_at IS NULL;

-- ShedLock: makes scheduled jobs run on one instance at a time.
CREATE TABLE shedlock (
    name        VARCHAR(64)  PRIMARY KEY,
    lock_until  TIMESTAMPTZ  NOT NULL,
    locked_at   TIMESTAMPTZ  NOT NULL,
    locked_by   VARCHAR(255) NOT NULL
);
