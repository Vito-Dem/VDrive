#!/bin/sh
# Backup cifrato giornaliero. Con "once" ne crea uno solo e termina.
set -eu
export PGPASSWORD="$POSTGRES_PASSWORD" GNUPGHOME=/tmp/gnupg
mkdir -p "$GNUPGHOME"
chmod 700 "$GNUPGHOME"

run_backup() {
    file="/backups/vdrive-$(date +%Y%m%d-%H%M%S).dump.gpg"
    pg_dump -h db -U vdrive_owner -d vdrive -Fc \
        | gpg --batch --yes --pinentry-mode loopback --passphrase-file /run/backup.key \
            --symmetric --cipher-algo AES256 --output "$file.tmp"
    mv "$file.tmp" "$file"
    ls -1t /backups/vdrive-*.dump.gpg | tail -n +15 | xargs -r rm --
    echo "Backup creato: $(basename "$file")"
}

if [ "${1:-}" = "once" ]; then
    run_backup
    exit 0
fi
while true; do
    run_backup || echo "Backup non riuscito" >&2
    sleep 86400
done
