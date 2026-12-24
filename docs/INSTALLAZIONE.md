# Installazione del server

## Requisiti

- Linux con Docker e Docker Compose.
- `openssl` e `gpg`.
- Un dominio o sottodominio che punti al server.
- Porte 80 e 443 raggiungibili da Internet, necessarie per il certificato HTTPS.

Il telefono accetta solo certificati validi. Con un server in casa servono IP pubblico o DNS dinamico e l'apertura delle sole porte 80 e 443 verso il server. In alternativa si può usare una VPN, ma il certificato va comunque gestito.

## Avvio

```sh
git clone https://github.com/Vito-Dem/VDrive.git
cd VDrive/deploy
./setup.sh api.tuodominio.it
docker compose up -d --build
docker compose ps
```

Il comando `setup.sh` crea `.env` e `backup.key`. Non vanno mai caricati su Git.

**Salva `backup.key` fuori dal server, per esempio in un password manager.** Senza questa chiave i backup non si possono ripristinare.

## Firewall

Con UFW:

```sh
sudo ufw default deny incoming
sudo ufw allow OpenSSH
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw enable
```

Docker pubblica solo le porte 80 e 443. Database e API restano su una rete interna.

## Utenti

Crea il primo amministratore sul server:

```sh
docker compose exec api python -m app.cli admin EMAIL
```

Il comando chiede la password, di almeno 10 caratteri. Ripetilo con la stessa email per reimpostarla. Per correggere un'email: `python -m app.cli set-email ATTUALE NUOVA`.

Il link "password dimenticata" parte tramite il servizio VdMail: in `.env` servono `VDRIVE_PUBLIC_URL`, `VDMAIL_URL`, `VDMAIL_CLIENT_ID` e `VDMAIL_CLIENT_SECRET`, e il container `api` deve poter raggiungere quell'indirizzo (la rete `internal` non esce su Internet: con VdMail sullo stesso server collega `api` alla sua rete, come in `compose.cloudflare.yml`).

Gli altri utenti si creano dal sito, nella pagina **Utenti**. In VDrive apri **Altro → Impostazioni → Server** e accedi a `https://api.tuodominio.it`.

## Dispositivi

Ognuno scollega i propri dispositivi dalla pagina **Account** del sito. Dal server:

```sh
docker compose exec api python -m app.cli users
docker compose exec api python -m app.cli devices
docker compose exec api python -m app.cli revoke ID_DISPOSITIVO
```

Se perdi il telefono, revoca subito il dispositivo.

## Backup

Backup giornaliero alle 3:30 con `crontab -e`:

```cron
30 3 * * * /percorso/VDrive/deploy/backup.sh >> /var/log/vdrive-backup.log 2>&1
```

Copia la cartella `deploy/backups` su un altro disco o servizio. I file sono cifrati, ma un backup che resta solo sul server non protegge da guasti o furti.

Almeno ogni tre mesi prova il ripristino su un server di prova:

```sh
./restore.sh backups/NOME_FILE.dump.gpg
```

## Aggiornamenti

```sh
git pull
docker compose pull
docker compose up -d --build
```

Fai prima un backup. Abilita anche gli aggiornamenti automatici di sicurezza del sistema operativo.

## Firma stabile dell'APK

Finché non imposti questa firma, ogni build può richiedere la disinstallazione dell'app, che cancella i dati non ancora sincronizzati.

Sul server, fuori dal repository:

```sh
password=$(openssl rand -hex 24)
docker run --rm -v "$PWD:/key" eclipse-temurin:17-jre keytool -genkeypair \
  -keystore /key/vdrive.keystore -storetype PKCS12 -alias vdrive -keyalg RSA -keysize 4096 \
  -validity 10000 -storepass "$password" -keypass "$password" -dname "CN=VDrive"
echo "$password"
base64 -w0 vdrive.keystore
```

Su GitHub apri **Settings → Secrets and variables → Actions** e crea:

- `VDRIVE_KEYSTORE_B64` con il testo prodotto da `base64`.
- `VDRIVE_KEYSTORE_PASSWORD` con la password.

Conserva password e file keystore in un password manager. Senza di loro non puoi aggiornare l'app firmata.
