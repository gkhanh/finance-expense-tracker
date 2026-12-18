#!/usr/bin/env sh
# Puts the app on one small Ubuntu server (for example AWS EC2 t4g.small), from your computer.
# The server only runs the app: it is too small to build it. Guide: docs/runbooks/small-server.md
#
#   SSH_KEY=~/Downloads/key.pem sh deploy/scripts/server.sh setup  ubuntu@<ip>   # once
#   SSH_KEY=~/Downloads/key.pem sh deploy/scripts/server.sh deploy ubuntu@<ip>   # every new version
#
# "deploy" ships the commit you have checked out. It must be on GitHub, because the server takes the
# matching files in deploy/ from there.
set -eu
cd "$(dirname "$0")/../.."

DIR=/opt/finance-tracker
SERVICES="identity-service banking-core bank-simulator notification-service"

action="${1:-}"
host="${2:-}"
[ -n "$host" ] || { sed -n '2,9p' "$0"; exit 2; }
# SSH can be replaced, for a trial against a container: SSH="docker exec -i name".
remote() {
    if [ -n "${SSH:-}" ]; then
        $SSH sh -c "$1"
    else
        ssh ${SSH_KEY:+-i "$SSH_KEY"} -o StrictHostKeyChecking=accept-new "$host" "$1"
    fi
}

case "$action" in
    setup)
        repository="$(git remote get-url origin)"
        ip="${host#*@}"
        # sslip.io answers every name like 1-2-3-4.sslip.io with that address: a free name, so that
        # Caddy can get a certificate. Your own domain works too: SITE=finance.example.com.
        site="${SITE:-$(echo "$ip" | tr . -).sslip.io}"
        remote "set -eu
            if [ ! -f /swapfile ]; then
                # The app needs about 1 GB; parts it rarely uses wait in swap (docs/learn/small-server.md).
                sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile > /dev/null
                sudo swapon /swapfile && echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab > /dev/null
            fi
            if ! command -v docker > /dev/null; then
                curl -fsSL https://get.docker.com | sudo sh > /dev/null
                sudo usermod -aG docker \"\$(id -un)\"
            fi
            # Container logs would fill the disk one day.
            sudo mkdir -p /etc/docker
            echo '{ \"log-driver\": \"json-file\", \"log-opts\": { \"max-size\": \"20m\", \"max-file\": \"5\" } }' \
                | sudo tee /etc/docker/daemon.json > /dev/null && sudo systemctl restart docker
            if [ ! -d $DIR ]; then
                sudo git clone --quiet $repository $DIR && sudo chown -R \"\$(id -un)\" $DIR
            fi
            cd $DIR
            # Random passwords and keys, made on the server: they never travel and are never shown.
            sh deploy/scripts/generate-dev-secrets.sh > /dev/null
            sed -i '/^\\(SITE_ADDRESS\\|IMAGE_PREFIX\\|SERVER_SIZE\\|SANDBOX_ENABLED\\)=/d' deploy/.env
            printf 'SITE_ADDRESS=%s\\nIMAGE_PREFIX=finance-tracker\\nSERVER_SIZE=small\\n' '$site' >> deploy/.env
            # Play money for the wallet: a demo has no real bank behind it.
            echo SANDBOX_ENABLED=true >> deploy/.env
            echo 'Ready for: deploy. The site will be https://$site'"
        ;;
    deploy)
        commit="$(git rev-parse HEAD)"
        [ -z "$(git status --porcelain)" ] || { echo "Commit your changes first." >&2; exit 1; }
        git fetch --quiet origin
        [ -n "$(git branch -r --contains "$commit")" ] || { echo "Push $commit to GitHub first." >&2; exit 1; }

        # The server's processor decides: x86 (t3, Lightsail) or ARM (t4g, Graviton).
        case "$(remote "uname -m")" in
            aarch64 | arm64) platform=linux/arm64 ;;
            *) platform=linux/amd64 ;;
        esac
        echo "Building the images of $commit for $platform"
        for service in $SERVICES; do
            docker build --quiet --platform "$platform" -f "services/$service/Dockerfile" \
                -t "finance-tracker/$service:$commit" . > /dev/null
        done
        docker build --quiet --platform "$platform" -t "finance-tracker/web:$commit" web > /dev/null

        echo "Copying them to $host"
        images=""
        for name in $SERVICES web; do images="$images finance-tracker/$name:$commit"; done
        # shellcheck disable=SC2086
        docker save $images | gzip -1 | remote "gunzip | docker load > /dev/null"

        echo "Starting $commit"
        # Setup cloned the default branch, which may be older: fill in the secrets this commit needs.
        # The script only adds missing values, so existing passwords stay.
        # deploy.sh checks the site from outside and goes back to the previous version if it fails.
        remote "cd $DIR && git fetch --quiet origin && git checkout --quiet --detach $commit \
            && sh deploy/scripts/generate-dev-secrets.sh > /dev/null \
            && ${CURL_OPTIONS:+CURL_OPTIONS=$CURL_OPTIONS} sh deploy/scripts/deploy.sh $commit"
        ;;
    *) sed -n '2,9p' "$0"; exit 2 ;;
esac
