#!/bin/sh
# Backup cifrato giornaliero. Con "once" ne crea uno solo e termina.
# pipefail: senza, un pg_dump fallito passerebbe inosservato e gpg cifrerebbe un contenuto vuoto.
set -euo pipefail
export PGPASSWORD="$POSTGRES_PASSWORD" GNUPGHOME=/tmp/gnupg
mkdir -p "$GNUPGHOME"
chmod 700 "$GNUPGHOME"

# Quando Docker riavvia i container da solo, per esempio all'accensione del PC, non rispetta
# depends_on: il database può essere ancora in fase di recupero.
wait_for_db() {
    attempts=60
    until pg_isready -q -h db -U vdrive_owner -d vdrive; do
        attempts=$((attempts - 1))
        if [ "$attempts" -le 0 ]; then
            echo "Il database non risponde" >&2
            return 1
        fi
        sleep 2
    done
}

# Dentro un "if" o un "||" la shell ignora set -e: ogni passo controlla da sé il proprio esito.
run_backup() {
    wait_for_db || return 1
    file="/backups/vdrive-$(date +%Y%m%d-%H%M%S).dump.gpg"
    if ! pg_dump -h db -U vdrive_owner -d vdrive -Fc \
        | gpg --batch --yes --pinentry-mode loopback --passphrase-file /run/backup.key \
            --symmetric --cipher-algo AES256 --output "$file.tmp"; then
        rm -f "$file.tmp"
        return 1
    fi
    mv "$file.tmp" "$file" || return 1
    echo "Backup creato: $(basename "$file")"
    # Solo ora che ce n'è uno nuovo e valido si eliminano i più vecchi.
    ls -1t /backups/vdrive-*.dump.gpg | tail -n +15 | xargs -r rm --
}

if [ "${1:-}" = "once" ]; then
    run_backup
    exit
fi
while true; do
    if run_backup; then
        sleep 86400
    else
        echo "Backup non riuscito: nuovo tentativo tra ${RETRY_SECONDS:-300} secondi" >&2
        sleep "${RETRY_SECONDS:-300}"
    fi
done
