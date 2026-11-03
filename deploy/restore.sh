#!/bin/sh
# Ripristina un backup sostituendo i dati attuali. Uso: ./restore.sh file.dump.gpg
set -eu
cd "$(dirname "$0")"
file="${1:?Indica il file di backup}"

gpg --batch --yes --quiet --pinentry-mode loopback --passphrase-file backup.key --decrypt "$file" \
    | docker compose exec -T db pg_restore -U vdrive_owner -d vdrive --clean --if-exists --no-owner --exit-on-error
docker compose exec -T db psql -U vdrive_owner -d vdrive -v ON_ERROR_STOP=1 -c \
    "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO vdrive_app; GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO vdrive_app;"
echo "Ripristino completato"
