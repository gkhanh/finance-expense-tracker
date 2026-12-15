-- The application connects as core_app, which does not own the tables any more. It can read and
-- write rows, but not change the schema, and not touch the history of the ledger. Before, code
-- running as the owner could have dropped the append-only triggers.
--
-- Skipped where the role does not exist or still migrates itself (a database of its own user).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'core_app') AND current_user <> 'core_app' THEN
        GRANT USAGE ON SCHEMA public TO core_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO core_app;
        REVOKE UPDATE, DELETE ON journal_entries, postings, admin_actions FROM core_app;
        -- Tables of later migrations.
        ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO core_app;
    END IF;
END;
$$;
