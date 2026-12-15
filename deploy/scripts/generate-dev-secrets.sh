#!/usr/bin/env sh
# Creates the secrets for running Finance Tracker locally with Docker Compose:
#   - deploy/.env (from .env.example) with random passwords and keys
#   - deploy/secrets/jwt-private.pem, the RSA key that signs access tokens
#
# Safe to run again: only missing values and "change-me..." placeholders are replaced.
# Never change OTP_PEPPER or TOTP_ENCRYPTION_KEY once users exist: existing codes and 2FA
# secrets would stop working. On a server, secrets come from AWS SSM Parameter Store (M5).
set -eu

DEPLOY_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ENV_FILE="$DEPLOY_DIR/.env"
SECRETS_DIR="$DEPLOY_DIR/secrets"

command -v openssl >/dev/null 2>&1 || { echo "openssl is required" >&2; exit 1; }

if [ ! -f "$ENV_FILE" ]; then
  cp "$DEPLOY_DIR/.env.example" "$ENV_FILE"
  echo "Created $ENV_FILE from .env.example"
fi

# set_secret KEY VALUE: writes KEY=VALUE if KEY is missing, empty or still a change-me placeholder.
set_secret() {
  key="$1"
  value="$2"
  current="$(grep -E "^$key=" "$ENV_FILE" | head -n 1 | cut -d= -f2- || true)"
  case "$current" in
    "" | change-me*)
      grep -vE "^$key=" "$ENV_FILE" > "$ENV_FILE.tmp" || true
      printf '%s=%s\n' "$key" "$value" >> "$ENV_FILE.tmp"
      mv "$ENV_FILE.tmp" "$ENV_FILE"
      echo "  set $key"
      ;;
  esac
}

echo "Filling in $ENV_FILE"
set_secret POSTGRES_SUPERUSER_PASSWORD "$(openssl rand -hex 24)"
set_secret IDENTITY_DB_PASSWORD "$(openssl rand -hex 24)"
set_secret CORE_DB_PASSWORD "$(openssl rand -hex 24)"
set_secret CORE_DB_OWNER_PASSWORD "$(openssl rand -hex 24)"
set_secret NOTIFICATION_DB_PASSWORD "$(openssl rand -hex 24)"
set_secret BANKSIM_DB_PASSWORD "$(openssl rand -hex 24)"
set_secret REDIS_PASSWORD "$(openssl rand -hex 24)"
set_secret OTP_PEPPER "$(openssl rand -hex 32)"
set_secret TOTP_ENCRYPTION_KEY "$(openssl rand -base64 32)"
set_secret BANK_API_KEY "$(openssl rand -hex 24)"
set_secret GRAFANA_PASSWORD "$(openssl rand -hex 12)"
set_secret BANK_WEBHOOK_SECRET "$(openssl rand -hex 32)"
chmod 600 "$ENV_FILE"

mkdir -p "$SECRETS_DIR"
if [ ! -f "$SECRETS_DIR/jwt-private.pem" ]; then
  # PKCS#8 PEM ("BEGIN PRIVATE KEY"), the format identity-service reads.
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$SECRETS_DIR/jwt-private.pem" 2>/dev/null
  # Readable by the container user (uid 10001). Fine for a developer machine only.
  chmod 644 "$SECRETS_DIR/jwt-private.pem"
  echo "Created $SECRETS_DIR/jwt-private.pem"
fi

echo "Done. Start everything with:"
echo "  docker compose -f deploy/docker-compose.yml --profile app up -d --build"
