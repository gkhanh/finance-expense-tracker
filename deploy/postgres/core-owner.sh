#!/bin/sh
# Moves the core database of an older installation from core_app to core_owner (Compose service
# "core-owner"). New volumes are created that way by init/. Safe to run at every start.
set -eu

psql -v ON_ERROR_STOP=1 -v password="$CORE_DB_OWNER_PASSWORD" -d postgres <<'SQL'
SELECT 'CREATE ROLE core_owner LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'core_owner') \gexec
ALTER ROLE core_owner PASSWORD :'password';
ALTER DATABASE core OWNER TO core_owner;
GRANT CONNECT ON DATABASE core TO core_app;
SQL

psql -v ON_ERROR_STOP=1 -d core <<'SQL'
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_tables WHERE schemaname = 'public' AND tableowner = 'core_app') THEN
        REASSIGN OWNED BY core_app TO core_owner;
        -- The version still running keeps working until the new one starts; V6 sets the final rights.
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO core_app;
        RAISE NOTICE 'The tables of core now belong to core_owner';
    END IF;
END;
$$;
SQL
