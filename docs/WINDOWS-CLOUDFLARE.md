# Backend su Windows con Cloudflare Tunnel

Il PC non apre porte verso Internet: `cloudflared` crea un tunnel in uscita verso Cloudflare.

## Cosa aspettarsi

- Con il PC spento il server non risponde. I viaggi restano sul telefono e si sincronizzano dopo.
- Cloudflare termina HTTPS, quindi tecnicamente può vedere il traffico, comprese le coordinate GPS.
- Attiva in Docker Desktop **Start Docker Desktop when you sign in**, così il backend riparte dopo il riavvio del PC.

## Installazione

1. Installa e avvia Docker Desktop, poi avvia VdMail: VDrive usa la sua rete Docker `vdmail`.
2. Nella dashboard di Cloudflare apri **Networking → Tunnels → Create Tunnel** e chiamalo `vdrive`. Lo stesso menu c'è anche in **Zero Trust → Networks → Connectors**.
3. Copia il token dal comando mostrato, cioè il testo lungo dopo `--token`. Non eseguire il comando: il connettore lo avvia Docker.
4. Nella scheda **Routes** scegli **Add route → Published application**: sottodominio e dominio, per esempio `drive.tuodominio.it`, e Service URL `http://api:8000`.
5. Avvia `deploy/Installa-VDrive.cmd` e incolla il token quando richiesto.
6. Scegli email e password dell'amministratore quando richiesto. Per il recupero via email vedi [password dimenticata](#password-dimenticata).
7. In VDrive apri **Altro → Impostazioni → Server** e accedi a `https://sottodominio.dominio` con gli stessi dati.

Il token e le altre password restano in `deploy/.env` sul PC. Non inviarli in chat e non caricarli su Git.

Gli altri utenti si creano dal sito, sullo stesso indirizzo, nella pagina **Utenti**. Se il recupero via email non è configurato e l'amministratore dimentica la password, avvia `deploy/Amministratore.cmd` e indica la stessa email.

## Password dimenticata

1. Nel pannello di VdMail, in **App**, crea un'app `VDrive` e copia client ID e client secret.
2. Compila queste righe in `deploy/.env` (se mancano, le aggiunge l'installazione) e avvia `Installa-VDrive.cmd`:

   ```sh
   VDRIVE_PUBLIC_URL=https://drive.tuodominio.it
   VDMAIL_CLIENT_ID=...
   VDMAIL_CLIENT_SECRET=...
   ```

3. Se il tuo account ha ancora un nome utente, entra nel sito e imposta l'email dalla pagina **Account**.

Se l'email non arriva, il motivo è nei log del container `api`.

## Backup

Il servizio `backup` crea un backup cifrato ogni giorno in `deploy/backups` e tiene gli ultimi 14.

- Copia `backup.key` in un password manager.
- Copia regolarmente `backups` fuori dal PC: un backup sullo stesso disco non protegge da guasti o furti.

Per ripristinare, sostituendo i dati attuali, da PowerShell in `deploy`:

```powershell
docker compose -f compose.yml -f compose.cloudflare.yml run --rm --entrypoint /usr/local/bin/restore.sh backup NOME_FILE.dump.gpg
```

## Aggiornamenti

Sostituisci i file con la versione nuova, mantenendo `.env`, `backup.key` e `backups`, poi avvia di nuovo `Installa-VDrive.cmd`. Aggiorna prima il server e poi l'app.

Passando dai codici di abbinamento agli utenti, i dati già presenti vanno al primo amministratore e il telefono già collegato continua a sincronizzare senza accedere di nuovo.
