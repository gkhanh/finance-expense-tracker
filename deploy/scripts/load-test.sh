#!/usr/bin/env sh
# Load test with k6 against a separate copy of the stack (docs/learn/scaling.md).
#
#   deploy/scripts/load-test.sh up                   # start it: built images, empty databases
#   deploy/scripts/load-test.sh run target           # create customers, run a profile, check the ledger
#   deploy/scripts/load-test.sh down                 # delete it, with its data
#
# Profiles: target, transfers, hot (deploy/k6/load.js). Stop other heavy programs first: everything,
# k6 included, shares this computer, so the numbers are only comparable with each other.
set -eu
cd "$(dirname "$0")/../.."

PROJECT=ft-load
K6=grafana/k6:2.4.0
compose() {
    docker compose -p "$PROJECT" -f deploy/docker-compose.yml -f deploy/docker-compose.loadtest.yml --profile app "$@"
}
k6() {
    # As root, because the results volume belongs to root.
    docker run --rm --user 0 --network "${PROJECT}_default" --volume ft-load-work:/work \
        --volume "$(pwd -W 2> /dev/null || pwd)/deploy/k6:/scripts:ro" "$@"
}

case "${1:-}" in
    up) compose up -d --build --wait ;;
    down)
        compose down --volumes --remove-orphans
        docker volume rm --force ft-load-work > /dev/null
        ;;
    run)
        export MSYS_NO_PATHCONV=1
        k6 --env USERS="${USERS:-2000}" "$K6" run --quiet --no-usage-report /scripts/provision.js
        # Remembered, so that the ledger is checked also after a failed threshold.
        code=0
        k6 --env PROFILE="${2:-target}" --env STEPS="${STEPS:-}" "$K6" \
            run --quiet --no-usage-report /scripts/load.js || code=$?
        # Fast and wrong would be worthless.
        problems="$(docker exec -i "$PROJECT-postgres-1" psql -qAt -v ON_ERROR_STOP=1 -U postgres -d core < deploy/scripts/ledger-checks.sql)"
        [ -z "$problems" ] || { echo "The ledger is NOT consistent: $problems" >&2; exit 1; }
        echo "Ledger checks: no problems"
        exit "$code"
        ;;
    *) sed -n '2,10p' "$0"; exit 2 ;;
esac
