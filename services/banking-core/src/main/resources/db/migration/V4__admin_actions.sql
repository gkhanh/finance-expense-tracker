-- banking-core M4: what staff did in the back office (docs/design/M4.md, slice 5).

CREATE TABLE admin_actions (
    id              UUID          PRIMARY KEY,
    admin_id        UUID          NOT NULL,
    -- As it was when they acted: the log stays readable if the user is renamed or removed.
    admin_username  VARCHAR(64)   NOT NULL,
    action          VARCHAR(32)   NOT NULL,
    -- What it was done to: a customer, a reconciliation issue, a day.
    target          VARCHAR(100)  NOT NULL,
    details         VARCHAR(500)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL
);
CREATE INDEX admin_actions_created_idx ON admin_actions (created_at DESC);

-- Append-only like the ledger: a log its subjects can edit proves nothing.
CREATE FUNCTION admin_actions_are_append_only() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_actions is append-only: % is not allowed', TG_OP;
END;
$$;
CREATE TRIGGER admin_actions_append_only BEFORE UPDATE OR DELETE ON admin_actions
    FOR EACH ROW EXECUTE FUNCTION admin_actions_are_append_only();
CREATE TRIGGER admin_actions_no_truncate BEFORE TRUNCATE ON admin_actions
    FOR EACH STATEMENT EXECUTE FUNCTION admin_actions_are_append_only();
