#!/usr/bin/env sh
# Replaces the contents of all databases with a backup.
#
#   deploy/scripts/restore.sh <backup folder> <postgres container>
#
# The services must be stopped first. The whole procedure is in docs/runbooks/backup-restore.md.
set -eu

backup="${1:?usage: restore.sh <backup folder> <postgres container>}"
container="${2:?usage: restore.sh <backup folder> <postgres container>}"

(cd "$backup" && sha256sum --check --quiet SHA256SUMS)

sql() { docker exec -i "$container" sh -c 'psql -v ON_ERROR_STOP=1 -qAt -U "$POSTGRES_USER" -d "$1"' sh "$1"; }

for database in identity core notification banksim; do
    open="$(echo "SELECT count(*) FROM pg_stat_activity WHERE datname = '$database'" | sql postgres)"
    if [ "$open" -ne 0 ]; then
        echo "$database is in use by $open connections. Stop the services first." >&2
        exit 1
    fi
done

for database in identity core notification banksim; do
    owner="$(echo "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = '$database'" | sql postgres)"
    {
        echo "DROP DATABASE $database;"
        echo "CREATE DATABASE $database OWNER $owner;"
        echo "REVOKE ALL ON DATABASE $database FROM PUBLIC;"
        # Not its owner (ADR-019). The rights on the tables are in the dump, this one is not.
        if [ "$database" = core ]; then echo "GRANT CONNECT ON DATABASE core TO core_app;"; fi
    } | sql postgres
    docker exec -i "$container" sh -c 'pg_restore -U "$POSTGRES_USER" --exit-on-error -d "$1"' sh "$database" \
        < "$backup/$database.dump"
    echo "Restored $database"
done

# Events that were on their way are lost with Kafka, or their effect is. Sending the last hours
# before the backup again is safe, because every consumer skips what it already knows.
for database in identity core; do
    echo "UPDATE outbox SET published_at = NULL
          WHERE published_at > (SELECT max(created_at) FROM outbox) - INTERVAL '6 hours'" | sql "$database"
done
# The backup knows refresh tokens that were replaced later and must not work again.
echo "UPDATE refresh_tokens SET revoked_at = now() WHERE revoked_at IS NULL" | sql identity
echo "Events of the last 6 hours will be sent again; everyone has to sign in again"
