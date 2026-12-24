# Piano VDrive: app gradevole e backend solido

## Contesto

VDrive ora è un'app di prova in un solo repo: compila e passa i test OBD, ma ha un'interfaccia minima e non è provata su auto. L'obiettivo è trasformarla in un'app personale per la Giulietta, curata e affidabile, con statistiche, errori, percorsi GPS su OpenStreetMap e backend su server proprio.

Scelte confermate: **più utenti con dati separati** (all'inizio utente singolo), **server proprio**, **stile sportivo scuro**, **registrazione offline con sincronizzazione**, app Android con Kotlin e backend FastAPI nello stesso repo.

## Struttura del repo

```text
android/   app Android (spostamento di app/ e file Gradle)
backend/   API, migrazioni, test, Dockerfile
deploy/    Docker Compose, Caddy, backup
docs/      API, sicurezza, installazione server
```

Build separate su GitHub Actions: l'APK parte solo per modifiche ad `android/`, il backend solo per `backend/` e `deploy/`.

## App Android

**Base tecnica:** Kotlin, Jetpack Compose, Material 3, Room, WorkManager, DataStore, OkHttp e MapLibre. Tile OpenStreetMap da provider compatibile con l'uso previsto, scelto e verificato durante l'implementazione.

**Stile sportivo scuro**
- Sfondo quasi nero, superfici grafite, un rosso come unico accento forte, senza logo Alfa.
- Numeri grandi con cifre tabellari, testi essenziali, grafici sobri.
- Stati chiari per auto, OBD, GPS e sincronizzazione.
- Contrasto AA, target touch ampi, vibrazioni e animazioni discrete.
- Durante la guida: solo lettura, nessuna azione necessaria, schermo Live leggibile in un colpo d'occhio.

**Schermate**
1. **Primo avvio:** permessi spiegati, scelta Uconnect e vLinker, associazione al server, prova connessione.
2. **Home:** stato auto, ultimo viaggio, consumo recente, errori aperti.
3. **Live:** velocità, giri, temperatura, tensione, stato registrazione.
4. **Viaggi:** elenco per giorno, con km, durata e consumo.
5. **Dettaglio viaggio:** mappa colorata per velocità, grafici, tempo al minimo e fermate.
6. **Statistiche:** settimana, mese, anno; consumo, km, velocità, trend.
7. **Diagnosi:** errori attivi e in sospeso, storico, descrizione. Nessuna cancellazione.
8. **Rifornimenti:** litri, prezzo, spesa e km, tutti facoltativi; si completano anche dal sito. Con i km calibrano il consumo.
9. **Impostazioni:** dispositivi, server, sincronizzazione, esportazione, cancellazione dati, zone private.

**Registrazione**
- Riutilizza `ObdCodec.kt`, mantenendo la whitelist in sola lettura e aggiungendo solo `03`, `07`, `0A`, `0902` e PID di lettura utili.
- Divide `ProbeService.kt` in trasporto Bluetooth, sessione OBD, GPS e registratore viaggi. `CarCompanionService.kt` resta il segnale di avvio.
- Macchina a stati: `Idle → WaitingAdapter → Recording → Finishing → Synced`, con riconnessione e recupero dopo crash.
- Tutto viene salvato prima in Room; WorkManager invia a blocchi con retry.
- Consumo: PID `015E` se disponibile, altrimenti stima dichiarata come tale e calibrata con i rifornimenti.

**Protezione sul telefono:** token cifrati con Android Keystore, nessun backup, HTTPS obbligatorio, log senza coordinate né token.

## Backend

**Stack:** FastAPI, SQLAlchemy async, Alembic, Pydantic, PostgreSQL con PostGIS, Docker Compose, Caddy per HTTPS.

**Dati:** `users`, `devices`, `vehicles`, `trips`, `samples`, `dtc_events`, `fuel_logs`, `trip_stats`, `audit_log`. Per pochi utenti basta PostgreSQL normale con indici adatti; niente microservizi o code esterne.

**API `/v1`:** mantiene gli endpoint già definiti per viaggi, campioni, errori, rifornimenti e statistiche, più abbinamento dispositivo, esportazione e cancellazione. Upload idempotenti con UUID e `ON CONFLICT DO NOTHING`, limiti di dimensione e validazione stretta di tutti i valori.

**Sicurezza**
- Accesso di app e sito con email e password, con recupero via email; gli utenti li crea un amministratore.
- Access token da 15 minuti, refresh token a rotazione salvato solo come hash, con rilevamento riuso e revoca del dispositivo.
- Nessuna registrazione pubblica, documentazione API disattivata in produzione.
- HTTPS con redirect e HSTS, rate limit, header di sicurezza, CORS disattivato.
- Postgres mai esposto su Internet; utente DB con privilegi minimi; container non root; segreti in file `.env` fuori dal repo.
- Log senza coordinate e token. Le posizioni sono dati sensibili: esportazione, cancellazione completa e zone private attorno ai luoghi scelti.
- Backup giornalieri cifrati, conservati fuori dal server e con ripristino provato.
- Controlli CI: Bandit, `pip-audit`, Gitleaks, Dependabot, scansione immagini.

## Fasi

1. **Riorganizzazione:** nuova struttura, CI separata, tema, navigazione e dati finti per valutare l'aspetto.
2. **Backend:** schema, autenticazione, API, test e Docker.
3. **Registrazione reale:** Room, stati, OBD, GPS, viaggi e recupero errori.
4. **Sincronizzazione e schermate:** viaggi, mappa, statistiche, diagnosi e rifornimenti.
5. **Server e rilascio:** installazione, HTTPS, backup e firma stabile.
6. **Prove in auto:** correzioni basate sui log reali, comprese le letture del vLinker.

## Da definire durante il lavoro

- **Server:** dominio e tipo (VPS o casa). Con server domestico si valuta l'accesso via VPN o tunnel invece di aprire porte.
- **Firma APK:** i secret vanno impostati da te su GitHub, perché questa sessione non può farlo.
- **Avvio automatico:** dipende dal test con Uconnect e vLinker. Alternativa: avvio manuale con una notifica o un widget.
- **DPF e altre centraline:** fuori dalla prima versione finché i comandi non sono verificati sulla tua auto.

## Verifica

- **App:** test su `ObdCodec`, stati, statistiche e Room; screenshot Compose su piccolo e grande formato, tema scuro; build APK in CI.
- **Backend:** pytest con PostgreSQL reale, inclusi token riusati, accesso negato, payload troppo grandi e invii duplicati.
- **Sicurezza:** scansioni CI pulite, porte esposte solo 80 e 443, HTTPS verificato, ripristino backup provato.
- **End-to-end:** simulatore ELM327 → viaggio registrato offline → rete riattivata → dati sul server senza duplicati.
- **Auto reale:** viaggio con app in background, poi confronto tra km, velocità GPS, velocità OBD e consumo da rifornimento.
