#!/usr/bin/env sh
# Proves that the newest backup can be restored: puts it into a temporary Postgres with the same
# restore.sh as in an emergency, and checks the ledger. Touches nothing that is running.
#
#   deploy/scripts/restore-drill.sh [backup folder]
set -eu
cd "$(dirname "$0")/../.."

backup="${1:-$(find deploy/backups -mindepth 1 -maxdepth 1 -type d -name '2*' | sort | tail -n 1)}"
[ -n "$backup" ] || { echo "There is no backup in deploy/backups" >&2; exit 1; }
if [ -z "$(find "$backup" -maxdepth 0 -mtime -2)" ]; then
    echo "The newest backup is older than two days: $backup. Is the nightly job running?" >&2
    exit 1
fi

name="finance-tracker-restore-drill"
trap 'docker rm --force --volumes "$name" > /dev/null 2>&1 || true' EXIT
started="$(date +%s)"
docker run --detach --name "$name" --env POSTGRES_USER=postgres --env POSTGRES_PASSWORD=drill \
    --env IDENTITY_DB_PASSWORD=drill --env CORE_DB_PASSWORD=drill --env NOTIFICATION_DB_PASSWORD=drill \
    --env BANKSIM_DB_PASSWORD=drill --env CORE_DB_OWNER_PASSWORD=drill \
    --volume "$(pwd -W 2> /dev/null || pwd)/deploy/postgres/init:/docker-entrypoint-initdb.d:ro" \
    postgres:16.16-alpine > /dev/null
# Over TCP: while the init scripts run, the server answers only on its local socket.
until docker exec "$name" pg_isready --quiet --host 127.0.0.1 --username postgres; do sleep 1; done

sh deploy/scripts/restore.sh "$backup" "$name"

# As core_app: the application must get its rights back too, not only the data.
problems="$(docker exec -i "$name" psql -qAt -v ON_ERROR_STOP=1 -U core_app -d core < deploy/scripts/ledger-checks.sql)"
if [ -n "$problems" ]; then
    echo "The restored ledger is NOT consistent:" >&2
    echo "$problems" >&2
    exit 1
fi
count() { docker exec "$name" psql -qAt -U postgres -d "$1" -c "SELECT count(*) FROM $2"; }
echo "Drill passed in $(($(date +%s) - started)) s: $backup"
echo "  users $(count identity users), wallets $(count core "accounts WHERE owner_id IS NOT NULL"), journal entries $(count core journal_entries), notifications $(count notification notifications)"
echo "  ledger checks: no problems"
