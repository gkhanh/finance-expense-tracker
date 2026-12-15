#!/bin/sh
# Creates one database and one login role per service (database-per-service).
# Each role owns only its own database, and PUBLIC loses access, so a bug or a leaked
# password in one service cannot read another service's data.
# Postgres runs this once, when the data volume is empty.
set -eu

create_service_database() {
    database="$1"
    role="$2"
    password="$3"

    # psql variables (:"role", :'password') quote values safely.
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
        -v role="$role" -v password="$password" -v database="$database" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
CREATE DATABASE :"database" OWNER :"role";
REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
SQL
    echo "Created database '$database' owned by role '$role'"
}

create_service_database identity     identity_app     "$IDENTITY_DB_PASSWORD"
create_service_database core         core_owner       "$CORE_DB_OWNER_PASSWORD"
create_service_database notification notification_app "$NOTIFICATION_DB_PASSWORD"
create_service_database banksim      banksim_app      "$BANKSIM_DB_PASSWORD"

# The ledger's tables belong to core_owner, which only runs migrations. The application connects
# as core_app and gets its rights from migration V6.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -v password="$CORE_DB_PASSWORD" <<'SQL'
CREATE ROLE core_app LOGIN PASSWORD :'password';
GRANT CONNECT ON DATABASE core TO core_app;
SQL
