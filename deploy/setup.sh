#!/bin/sh
# Crea i segreti una sola volta. Uso: ./setup.sh api.tuodominio.it
set -eu
cd "$(dirname "$0")"
domain="${1:?Indica il dominio del server}"

umask 077
if [ -e .env ]; then
    echo ".env esiste già: non lo sovrascrivo." >&2
    exit 1
fi
{
    echo "VDRIVE_DOMAIN=$domain"
    echo "VDRIVE_PUBLIC_URL=https://$domain"
    echo "POSTGRES_PASSWORD=$(openssl rand -hex 32)"
    echo "VDRIVE_APP_DB_PASSWORD=$(openssl rand -hex 32)"
    echo "VDRIVE_JWT_SECRET=$(openssl rand -hex 48)"
} > .env
[ -e backup.key ] || openssl rand -hex 48 > backup.key
echo "Creati .env e backup.key. Conserva backup.key anche fuori dal server."
