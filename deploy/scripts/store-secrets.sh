#!/usr/bin/env sh
# Run once from your own machine: creates the production secrets in SSM Parameter Store with
# random values. Parameters that exist are kept, so it is safe to run again after a new one is added.
#
#   SITE_ADDRESS=bank.example.com IMAGE_PREFIX=ghcr.io/<owner>/<repo> deploy/scripts/store-secrets.sh
set -eu

SSM_PATH="${SSM_PATH:-/finance-tracker/prod}"
: "${SITE_ADDRESS:?set SITE_ADDRESS to the public host name}"
: "${IMAGE_PREFIX:?set IMAGE_PREFIX, e.g. ghcr.io/<owner>/<repo>}"

put() {
    if aws ssm get-parameter --name "$SSM_PATH/$1" > /dev/null 2>&1; then
        echo "  keep $1"
        return
    fi
    # The value goes through a private file, not the command line, where other users could see it.
    file="$(mktemp)"
    printf '%s' "$2" > "$file"
    aws ssm put-parameter --name "$SSM_PATH/$1" --type "$3" --value "file://$file" > /dev/null
    rm -f "$file"
    echo "  created $1"
}

put SITE_ADDRESS "$SITE_ADDRESS" String
put IMAGE_PREFIX "$IMAGE_PREFIX" String
put POSTGRES_SUPERUSER postgres String
for name in POSTGRES_SUPERUSER_PASSWORD IDENTITY_DB_PASSWORD CORE_DB_PASSWORD CORE_DB_OWNER_PASSWORD NOTIFICATION_DB_PASSWORD \
    BANKSIM_DB_PASSWORD REDIS_PASSWORD BANK_API_KEY GRAFANA_PASSWORD; do
    put "$name" "$(openssl rand -hex 24)" SecureString
done
put OTP_PEPPER "$(openssl rand -hex 32)" SecureString
put BANK_WEBHOOK_SECRET "$(openssl rand -hex 32)" SecureString
put TOTP_ENCRYPTION_KEY "$(openssl rand -base64 32)" SecureString
put JWT_PRIVATE_KEY "$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2> /dev/null)" SecureString

echo "Add others by hand if you use them: GOOGLE_CLIENT_ID, MAIL_HOST, MAIL_PORT, MAIL_USERNAME,"
echo "MAIL_PASSWORD, MAIL_SMTP_AUTH, MAIL_STARTTLS, MAIL_FROM, ALERT_EMAIL_TO, SANDBOX_ENABLED, BACKUP_BUCKET."
