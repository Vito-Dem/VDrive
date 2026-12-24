# VDrive

App Android per statistiche, errori e percorsi dell'auto, con backend su server proprio.

- **App:** registra OBD e GPS sul telefono, mostra dati live, viaggi, mappe OpenStreetMap, statistiche, errori e rifornimenti.
- **Backend:** FastAPI e PostgreSQL, con HTTPS, backup cifrati e test automatici.
- **Sito web:** sullo stesso indirizzo del server, panoramica del periodo, viaggi con mappa e grafici, errori in sola lettura, rifornimenti da aggiungere e completare, anche importando la ricevuta PDF Enilive, consumi reali e stimati settimana per settimana, più la gestione degli utenti.
- **OBD:** durante i viaggi solo lettura. Dalla schermata **Diagnosi** l'app cerca le centraline, ne legge gli errori e può cancellarli una centralina alla volta, a motore spento e con doppia conferma. Non scrive configurazioni e non esegue procedure. **Diagnosi → Esplora tutti i dati** elenca tutto ciò che le centraline rispondono, e lo salva in un file e sul server.

Documentazione: [Windows e Cloudflare](docs/WINDOWS-CLOUDFLARE.md), [installazione](docs/INSTALLAZIONE.md), [sicurezza](docs/SICUREZZA.md), [API](docs/API.md), [piano](docs/PIANO.md).

## Installare l'app

GitHub Actions compila l'APK a ogni modifica in `android/`. Quelle di `main` finiscono in **Releases**: la prima volta scarica `VDrive.apk` e installalo, poi basta **Altro → Impostazioni → Cerca e installa aggiornamenti**. Serve Android 13 o superiore e la firma stabile descritta in `docs/INSTALLAZIONE.md`. Aggiorna prima il server e poi l'app.

## Sito web delle statistiche

Apri l'indirizzo del server nel browser, per esempio `https://drive.tuodominio.it`. Sito e app usano la stessa email e la stessa password. La sessione del sito dura 30 giorni; **Esci** la revoca subito.

Ogni utente vede soltanto i propri dati. Dalla pagina **Account** cambia email e password e scollega i dispositivi persi. Gli amministratori hanno anche la pagina **Utenti**, per creare, disattivare e reimpostare gli account. Il primo amministratore si crea sul PC del server con `deploy/Amministratore.cmd`.

**Password dimenticata.** Dalla pagina di accesso, o dall'app, si chiede un link via email: vale un'ora, si usa una volta sola e scollega tutti i dispositivi. L'email parte tramite VdMail ([configurazione](docs/WINDOWS-CLOUDFLARE.md#password-dimenticata)). Senza VdMail la password la reimposta un amministratore dalla pagina **Utenti** o `deploy/Amministratore.cmd` sul PC del server.

Chi ha un account nato con il nome utente continua a usarlo finché non imposta la propria email dalla pagina **Account**: dati e telefoni collegati restano gli stessi.

## Prima prova in auto

1. Abbina Uconnect e vLinker nelle impostazioni Bluetooth del telefono.
2. Apri VDrive e completa la configurazione.
3. Con il motore acceso, apri **Altro → Impostazioni → Prova connessione** e premi **Prova subito**.
4. Con l'app in background, spegni e riaccendi l'auto: nel log devono comparire la connessione e l'inizio del viaggio.
5. Ripeti dopo qualche ora, per capire se il vLinker richiede il pulsante o cambia indirizzo.

Il log può contenere dati tecnici dell'auto: controllalo prima di condividerlo.
