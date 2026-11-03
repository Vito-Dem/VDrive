#!/bin/sh
# Ripristina un backup: sostituisce i dati attuali.
set -eu
export PGPASSWORD="$POSTGRES_PASSWORD" GNUPGHOME=/tmp/gnupg
mkdir -p "$GNUPGHOME"
chmod 700 "$GNUPGHOME"
gpg --batch --yes --quiet --pinentry-mode loopback --passphrase-file /run/backup.key --decrypt "/backups/$1" \
    | pg_restore -h db -U vdrive_owner -d vdrive --clean --if-exists --no-owner --exit-on-error
psql -h db -U vdrive_owner -d vdrive -v ON_ERROR_STOP=1 -c \
    "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO vdrive_app; GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO vdrive_app;"
echo "Ripristino completato"
