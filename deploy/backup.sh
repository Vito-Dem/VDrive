#!/bin/sh
# Crea un backup cifrato e conserva gli ultimi 14. Uso: ./backup.sh [cartella]
set -eu
cd "$(dirname "$0")"
target="${1:-backups}"
mkdir -p "$target"
chmod 700 "$target"
file="$target/vdrive-$(date +%Y%m%d-%H%M%S).dump.gpg"

docker compose exec -T db pg_dump -U vdrive_owner -d vdrive -Fc \
    | gpg --batch --yes --pinentry-mode loopback --passphrase-file backup.key \
        --symmetric --cipher-algo AES256 --output "$file.tmp"
mv "$file.tmp" "$file"
chmod 600 "$file"
ls -1t "$target"/vdrive-*.dump.gpg | tail -n +15 | xargs -r rm --
echo "$file"
