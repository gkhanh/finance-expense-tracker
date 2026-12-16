#!/usr/bin/env sh
# Proves that the app fits on a 1 GB server and survives attacks (docs/learn/small-server.md).
#
#   sh deploy/scripts/small-server.sh up        # a pretend server (Docker in Docker) with the app on it
#   sh deploy/scripts/small-server.sh attack    # create customers, attack, check the ledger: 5 minutes
#   sh deploy/scripts/small-server.sh down      # delete it, with its data
#
# 900 MB, because Linux itself needs some of the 1 GB; 1 GB of swap; one processor. Docker runs inside
# the limit, the attacker outside.
set -eu
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")/../.."
HERE="$(pwd -W 2> /dev/null || pwd)"

SERVER=ft-small
K6=grafana/k6:2.4.0
APP="identity-service banking-core bank-simulator notification-service web"
compose() {
    docker exec -w /app/deploy "$SERVER" docker compose -f docker-compose.yml -f docker-compose.loadtest.yml \
        -f docker-compose.small.yml --profile app "$@"
}
k6() {
    # In the server's network, but not in its memory. As root, because the results volume belongs to root.
    docker run --rm --user 0 --network "container:$SERVER" --volume ft-small-work:/work \
        --volume "$HERE/deploy/k6:/scripts:ro" --env "BASE=http://$WEB" --env "USERS=${USERS:-100}" \
        --env "FLOOD=${FLOOD:-500}" --env "SWARM=${SWARM:-500}" "$K6" run --quiet --no-usage-report "$@"
}

case "${1:-}" in
    up)
        # Built outside: compiling needs more than 1 GB.
        docker compose -f deploy/docker-compose.yml --profile app build
        docker compose -f deploy/docker-compose.yml pull --quiet postgres kafka redis mailpit
        docker run -d --privileged --name "$SERVER" --memory 900m --memory-swap 1924m --cpus "${CPUS:-1}" \
            --env DOCKER_TLS_CERTDIR= --volume ft-small-docker:/var/lib/docker \
            --volume "$HERE/deploy:/app/deploy:ro" docker:29-dind > /dev/null
        until docker exec "$SERVER" docker info > /dev/null 2>&1; do sleep 1; done
        images="$(docker compose -f deploy/docker-compose.yml config --images)"
        for name in $APP; do images="$images finance-tracker/$name:local"; done
        # shellcheck disable=SC2086
        docker save $(printf '%s\n' $images | sort -u) | docker exec -i "$SERVER" docker load
        compose up -d --no-build --wait
        ;;
    attack)
        WEB="$(docker exec "$SERVER" docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' finance-tracker-web-1)"
        k6 /scripts/provision.js
        # Remembered, so that the ledger is checked also after a failed threshold.
        code=0
        k6 /scripts/attack.js || code=$?
        problems="$(docker exec -i "$SERVER" docker exec -i finance-tracker-postgres-1 psql -qAt -v ON_ERROR_STOP=1 -U postgres -d core < deploy/scripts/ledger-checks.sql)"
        [ -z "$problems" ] || { echo "The ledger is NOT consistent: $problems" >&2; exit 1; }
        echo "Ledger checks: no problems"
        crashes="$(docker exec "$SERVER" sh -c 'docker inspect -f "{{.Name}} {{.RestartCount}}" $(docker ps -aq)' | awk '$2 > 0')"
        [ -z "$crashes" ] || { echo "Services that crashed, and how often: $crashes" >&2; exit 1; }
        echo "Crashes: none"
        docker exec "$SERVER" sh -c 'cd /sys/fs/cgroup && echo "Memory: $(($(cat memory.current) / 1048576)) of 900 MB, swap: $(($(cat memory.swap.current) / 1048576)) MB"'
        exit "$code"
        ;;
    down)
        docker rm --force --volumes "$SERVER" > /dev/null
        docker volume rm --force ft-small-docker ft-small-work > /dev/null
        ;;
    *) sed -n '2,10p' "$0"; exit 2 ;;
esac
