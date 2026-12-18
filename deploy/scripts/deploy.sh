#!/usr/bin/env sh
# Deploys one commit on the server, and goes back to the previous one if it does not work.
#
#   deploy/scripts/deploy.sh <commit>      # the images must exist under this tag
#
# The commit selects the images AND the files in deploy/, so both always fit together.
# Database migrations are not rolled back: they must work with the previous version too
# (docs/runbooks/deploy.md).
set -eu

# Everything is in main(): git replaces this file while it runs, and sh reads scripts piece by piece.
main() {
    new="${1:?usage: deploy.sh <commit>}"
    cd "$(dirname "$0")/../.."
    state="deploy/.release"
    old="$(cat "$state" 2>/dev/null || true)"

    echo "Deploying $new (running: ${old:-nothing})"
    git fetch --quiet origin
    git checkout --quiet --detach "$new"
    # Before anything is touched: a missing image must not stop the running version. Images can
    # come from a registry or be loaded beforehand (deploy/scripts/server.sh), so pull what can be
    # pulled and then check that all of them are here.
    compose "$new" pull --quiet --ignore-pull-failures || true
    if ! compose "$new" config --images | xargs docker image inspect > /dev/null 2>&1; then
        echo "Images of $new are not available. Nothing was changed." >&2
        if [ -n "$old" ]; then git checkout --quiet --detach "$old"; fi
        exit 1
    fi

    if start "$new"; then
        echo "$new" > "$state"
        docker image prune --all --force --filter "until=336h" > /dev/null
        echo "Deployed $new"
        return
    fi

    compose "$new" ps --all >&2 || true
    compose "$new" logs --tail 50 >&2 || true
    if [ -z "$old" ]; then
        echo "FAILED, and there is no previous version to go back to." >&2
        exit 1
    fi
    echo "FAILED. Going back to $old" >&2
    git checkout --quiet --detach "$old"
    if start "$old"; then
        echo "Back on $old. $new was NOT deployed." >&2
    else
        echo "The previous version does not start either. Act now." >&2
    fi
    exit 1
}

compose() {
    tag="$1"
    shift
    # SERVER_SIZE=small in deploy/.env: the settings for 1 GB of memory.
    small=""
    if grep -q '^SERVER_SIZE=small$' deploy/.env; then
        small="-f deploy/docker-compose.small.yml"
    fi
    # shellcheck disable=SC2086
    IMAGE_TAG="$tag" docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.prod.yml $small --profile app "$@"
}

start() {
    compose "$1" up -d --remove-orphans --wait --wait-timeout 300 && check_edge
}

# From outside in, like a browser: the page, identity-service, and banking-core refusing a
# request without a token. The first certificate takes a moment, so it tries for a minute.
check_edge() {
    site="$(sed -n 's/^SITE_ADDRESS=//p' deploy/.env)"
    port="$(sed -n 's/^HTTPS_PORT=//p' deploy/.env)"
    tries=12
    while [ "$tries" -gt 0 ]; do
        if [ "$(status "/login")" = 200 ] && [ "$(status "/.well-known/jwks.json")" = 200 ] \
            && [ "$(status "/api/accounts/me")" = 401 ]; then
            return 0
        fi
        tries=$((tries - 1))
        sleep 5
    done
    echo "The containers are healthy but https://$site does not answer as expected" >&2
    return 1
}

status() {
    # CURL_OPTIONS=-k for a trial run with a local certificate.
    curl ${CURL_OPTIONS:-} --silent --output /dev/null --max-time 10 --write-out '%{http_code}' \
        --resolve "$site:${port:-443}:127.0.0.1" "https://$site:${port:-443}$1" || true
}

main "$@"; exit
