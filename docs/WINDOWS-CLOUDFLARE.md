# Backend su Windows con Cloudflare Tunnel

Il PC non apre porte verso Internet: `cloudflared` crea un tunnel in uscita verso Cloudflare.

## Cosa aspettarsi

- Con il PC spento il server non risponde. I viaggi restano sul telefono e si sincronizzano dopo.
- Cloudflare termina HTTPS, quindi tecnicamente può vedere il traffico, comprese le coordinate GPS.
- Attiva in Docker Desktop **Start Docker Desktop when you sign in**, così il backend riparte dopo il riavvio del PC.

## Installazione

1. Installa e avvia Docker Desktop.
2. Nella dashboard di Cloudflare apri **Networking → Tunnels → Create Tunnel** e chiamalo `vdrive`. Lo stesso menu c'è anche in **Zero Trust → Networks → Connectors**.
3. Copia il token dal comando mostrato, cioè il testo lungo dopo `--token`. Non eseguire il comando: il connettore lo avvia Docker.
4. Nella scheda **Routes** scegli **Add route → Published application**: sottodominio e dominio, per esempio `drive.vdspace.party`, e Service URL `http://api:8000`.
5. Avvia `deploy/Installa-VDrive.cmd` e incolla il token quando richiesto.
6. In VDrive apri **Altro → Impostazioni → Server**, inserisci `https://sottodominio.dominio` e il codice mostrato.

Il token e le altre password restano in `deploy/.env` sul PC. Non inviarli in chat e non caricarli su Git.

Per un nuovo codice avvia `deploy/Nuovo-Codice.cmd`. Il codice vale 10 minuti e una sola volta, e serve anche per entrare nel sito web delle statistiche, sullo stesso indirizzo.

## Backup

Il servizio `backup` crea un backup cifrato ogni giorno in `deploy/backups` e tiene gli ultimi 14.

- Copia `backup.key` in un password manager.
- Copia regolarmente `backups` fuori dal PC: un backup sullo stesso disco non protegge da guasti o furti.

Per ripristinare, sostituendo i dati attuali, da PowerShell in `deploy`:

```powershell
docker compose -f compose.yml -f compose.cloudflare.yml run --rm --entrypoint /usr/local/bin/restore.sh backup NOME_FILE.dump.gpg
```

## Aggiornamenti

Sostituisci i file con la versione nuova, mantenendo `.env`, `backup.key` e `backups`, poi avvia di nuovo `Installa-VDrive.cmd`.
