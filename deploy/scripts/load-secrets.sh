#!/usr/bin/env sh
# Runs on the server: writes the parameters under SSM_PATH to deploy/.env, and the signing key to
# deploy/secrets/jwt-private.pem. The instance role may read this path and nothing else.
set -eu
umask 077

SSM_PATH="${SSM_PATH:-/finance-tracker/prod}"
cd "$(dirname "$0")/.."

mkdir -p secrets
aws ssm get-parameters-by-path --path "$SSM_PATH" --with-decryption \
    --query 'Parameters[?!ends_with(Name, `/JWT_PRIVATE_KEY`)].[Name,Value]' --output text \
    | tr -d '\r' | awk -F '\t' '{ sub(".*/", "", $1); print $1 "=" $2 }' > .env.new
[ -s .env.new ] || { echo "No parameters under $SSM_PATH" >&2; rm -f .env.new; exit 1; }
aws ssm get-parameter --name "$SSM_PATH/JWT_PRIVATE_KEY" --with-decryption \
    --query Parameter.Value --output text | tr -d '\r' > secrets/jwt-private.pem.new

# Only replaced when both were read completely.
mv .env.new .env
mv secrets/jwt-private.pem.new secrets/jwt-private.pem
# The container runs as uid 10001 and must read the key.
chown 10001 secrets/jwt-private.pem 2> /dev/null || chmod 644 secrets/jwt-private.pem
echo "Wrote $(wc -l < .env) settings to deploy/.env"
