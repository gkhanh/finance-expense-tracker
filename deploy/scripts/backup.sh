#!/usr/bin/env sh
# Dumps every database and the avatars into deploy/backups/<time>/, and copies them to S3 if
# BACKUP_BUCKET is set in deploy/.env. Runs every night on the server (systemd timer).
# Restore: restore.sh. Prove that it works: restore-drill.sh.
set -eu
umask 077
cd "$(dirname "$0")/../.."

compose() { docker compose -f deploy/docker-compose.yml "$@"; }

# A backup that silently stops is found on the day it is needed, so a failure becomes an alert.
on_exit() {
    code=$?
    if [ "$code" -ne 0 ]; then
        echo "Backup FAILED" >&2
        rm -rf "$part"
        compose exec -T alertmanager amtool alert add BackupFailed severity=critical \
            --alertmanager.url=http://localhost:9093 --annotation=summary="The nightly backup failed" \
            --annotation=action="journalctl -u finance-tracker-backup" > /dev/null 2>&1 || true
    fi
}
stamp="$(date -u +%Y-%m-%dT%H%M%SZ)"
part="deploy/backups/.$stamp.part"
trap on_exit EXIT
mkdir -p "$part"

# pg_dump reads from one snapshot, so each file is consistent while the services keep working.
for database in identity core notification banksim; do
    compose exec -T postgres sh -c "pg_dump -U \"\$POSTGRES_USER\" --format=custom $database" > "$part/$database.dump"
    [ -s "$part/$database.dump" ]
done
compose --profile app exec -T identity-service sh -c "tar -C /app/data/avatars -cf - ." > "$part/avatars.tar"
# Detects a file that was damaged later, on disk or on the way to S3.
(cd "$part" && sha256sum ./*.dump avatars.tar > SHA256SUMS)

# Only a complete backup gets its final name.
mv "$part" "deploy/backups/$stamp"

bucket="$(sed -n 's/^BACKUP_BUCKET=//p' deploy/.env 2> /dev/null || true)"
if [ -n "$bucket" ]; then
    aws s3 cp --recursive --only-show-errors "deploy/backups/$stamp" "s3://$bucket/$stamp"
fi

# A week stays on the server; S3 keeps 35 days (lifecycle rule).
find deploy/backups -mindepth 1 -maxdepth 1 -type d -mtime +7 -exec rm -rf {} +
echo "Backup $stamp: $(du -sh "deploy/backups/$stamp" | cut -f1)${bucket:+, copied to s3://$bucket/$stamp}"
