#!/usr/bin/env sh
# Makes the bank simulator misbehave, for the drills in docs/interview/failure-drills.md.
#
#   deploy/scripts/chaos.sh duplicate   # every webhook arrives twice
#   deploy/scripts/chaos.sh shuffle     # webhooks arrive in the wrong order
#   deploy/scripts/chaos.sh lose        # webhooks never arrive
#   deploy/scripts/chaos.sh fail        # every payout fails
#   deploy/scripts/chaos.sh slow        # the bank pays, but answers after our timeout
#   deploy/scripts/chaos.sh off         # behave again (a restart does the same)
set -eu
cd "$(dirname "$0")/.."

duplicate=false shuffle=false lose=false rate=0.0 delay=0
case "${1:-}" in
    duplicate) duplicate=true ;;
    shuffle) shuffle=true ;;
    lose) lose=true ;;
    fail) rate=1.0 ;;
    slow) delay=7000 ;;
    off) ;;
    *) sed -n '2,10p' "$0"; exit 2 ;;
esac
body="{\"payoutFailureRate\":$rate,\"settleDelayMs\":2000,\"responseDelayMs\":$delay,\"duplicateWebhooks\":$duplicate,\"shuffleWebhooks\":$shuffle,\"loseWebhooks\":$lose}"

# From inside the container: there the API key is known, and it stays out of this shell.
docker compose exec -T bank-simulator bash -c '
    exec 3<>/dev/tcp/127.0.0.1/8083
    printf "PUT /v1/chaos HTTP/1.0\r\nAuthorization: Bearer %s\r\nContent-Type: application/json\r\nContent-Length: %s\r\n\r\n%s" \
        "$BANK_API_KEY" "${#1}" "$1" >&3
    cat <&3 | grep -q " 200 "' sh "$body"
echo "Bank simulator: $1"
