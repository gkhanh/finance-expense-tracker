#!/usr/bin/env sh
# Gives a registered user a role. There is no API for this on purpose: whoever can do it already
# has access to the server, so a stolen admin session cannot create more admins.
#
#   sh deploy/scripts/set-role.sh <username> CUSTOMER|FINANCE|ADMIN
#
# The role is in the next access token: sign in again, or wait at most 15 minutes.
set -eu

if [ "$#" -ne 2 ]; then
  echo "Usage: $0 <username> CUSTOMER|FINANCE|ADMIN" >&2
  exit 2
fi
case "$2" in
  CUSTOMER | FINANCE | ADMIN) ;;
  *) echo "Unknown role: $2" >&2; exit 2 ;;
esac

DEPLOY_DIR="$(cd "$(dirname "$0")/.." && pwd)"

# psql quotes :'name' itself, so the username cannot break out of the statement.
result="$(docker compose -f "$DEPLOY_DIR/docker-compose.yml" exec -T postgres \
  sh -c 'psql -U "$POSTGRES_USER" -d identity -v ON_ERROR_STOP=1 -qtA -v name="$1" -v role="$2"' sh "$1" "$2" <<'SQL'
WITH changed AS (
    UPDATE users SET role = :'role', updated_at = now(), version = version + 1
    WHERE lower(username) = lower(:'name') AND status = 'ACTIVE'
    RETURNING id, username
), logged AS (
    INSERT INTO audit_log (user_id, event, details, created_at)
    SELECT id, 'ROLE_CHANGED', 'role=' || :'role', now() FROM changed
)
SELECT username FROM changed;
SQL
)"

if [ -z "$result" ]; then
  echo "No active user with the username $1" >&2
  exit 1
fi
echo "$result is now $2"
