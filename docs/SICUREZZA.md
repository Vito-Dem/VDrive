# Sicurezza

## Dati protetti

I percorsi GPS rivelano abitudini e luoghi privati. Il sistema raccoglie solo dati dell'auto e della posizione, e ogni utente vede soltanto i propri.

## Scelte principali

| Area | Protezione |
|---|---|
| OBD | Whitelist: lettura dei dati, degli errori e dell'identificazione delle centraline. L'esplorazione usa solo servizi di lettura (OBD 01, 02, 06, 09; UDS 22; KWP2000 21 e 1A) e la scansione completa si ferma sotto 12,1 V per non scaricare la batteria. La cancellazione degli errori (UDS 14, KWP 14 e sessione estesa) passa solo con un permesso valido un minuto per la centralina indirizzata, creato dopo la doppia conferma; l'app controlla prima che il motore sia spento. Scrittura di configurazioni, routine, accesso protetto, reset e programmazione (2E, 2F, 31, 27, 11, 28, 85, 34–37, 3D) restano sempre bloccati. Ogni tentativo di cancellazione è registrato. |
| Accesso | Nessuna registrazione pubblica: gli utenti li crea un amministratore. Password di almeno 10 caratteri, salvate solo come hash Argon2id. Al massimo 10 accessi ogni 5 minuti per indirizzo e 10 errori ogni 15 minuti per utente. La risposta non rivela quali email esistono. |
| Password dimenticata | Il link arriva via email, vale un'ora e si usa una volta sola: è legato a email e password attuali e decade se una cambia. Il token sta dopo il `#`, fuori dai log, e l'indirizzo del sito è fisso in configurazione. La richiesta risponde sempre allo stesso modo e l'utente si cerca dopo. Al massimo un'email ogni 2 minuti per utente. La nuova password scollega tutti i dispositivi. |
| Utenti | Ogni lettura e scrittura è filtrata per utente; un test controlla tutte le rotte e fallisce se ne manca una. Nemmeno gli amministratori vedono i dati degli altri. Cambiare la password scollega gli altri dispositivi, disattivare un utente toglie subito l'accesso. |
| Sessioni | Access token da 15 minuti e refresh token a rotazione, salvati sul server solo come hash. |
| Token rubati | Un token vecchio o sostituito blocca il dispositivo. Se una risposta si perde, il telefono può ritentare. |
| Sito web | Stesso account del telefono. Cookie `__Host-` HttpOnly, Secure e SameSite=Strict, valido 30 giorni. Con il cookie i dati dell'auto si possono solo leggere, tranne i rifornimenti: le altre scritture e cancellazioni richiedono il token dell'app. Rifornimenti, accesso, uscita e gestione degli account controllano anche l'origine della richiesta. CSP senza script inline. |
| Telefono | La password non viene salvata. Refresh token cifrato con Android Keystore, nessun backup automatico, solo HTTPS. |
| Aggiornamento app | Solo su richiesta, dalle impostazioni. L'APK arriva dalle Releases di GitHub via HTTPS e Android lo accetta solo se firmato con la stessa chiave dell'app installata. |
| Trasporto | Solo HTTPS con HSTS. |
| API | Validazione stretta, limiti di dimensione e di tentativi. Documentazione disattivata in produzione. |
| Database | Non esposto a Internet. L'API non può modificare lo schema. |
| Container | Non root dove previsto dall'immagine, file system in sola lettura per l'API, privilegi rimossi. |
| Privacy | Le zone private non salvano coordinate sul telefono e quindi non arrivano al server. |
| Backup | Cifrati con AES-256. La chiave resta fuori dal repository. |
| Codice | Bandit, pip-audit, Gitleaks, Trivy e Dependabot. |

## Limiti noti

- La diagnosi raggiunge solo il CAN principale (pin 6 e 14). Le centraline sul CAN lento della Giulietta (pin 1 e 9) richiedono comandi del vLinker MS non ancora documentati.
- I nomi delle centraline sono indicativi: solo l'indirizzo del motore (0x10) è documentato.

- Il database del telefono non ha una cifratura aggiuntiva: si affida alla protezione di Android e al blocco schermo.
- Il limite di tentativi è in memoria e si azzera al riavvio dell'API.
- Chi controlla la casella email di un utente può reimpostarne la password: proteggila con una password diversa e la verifica in due passaggi.
- Una nuova email non viene verificata: un errore di battitura impedisce il recupero finché non la correggi.
- Chi conosce l'email di un utente può bloccarne i nuovi accessi sbagliando apposta la password. I dispositivi già collegati continuano a funzionare.
- Un amministratore non vede i dati degli altri, ma può reimpostarne la password ed entrare al loro posto. Chi gestisce il server può leggere il database.
- La sicurezza del server dipende da firewall, aggiornamenti del sistema e backup.
- I dati prima dell'attivazione di una zona privata non vengono modificati.

## Se perdi il telefono o un PC con il sito aperto

1. Entra nel sito da un altro dispositivo e apri **Account**: i browser compaiono come `Web · …`.
2. Premi **Scollega** accanto a quello perso. Può farlo anche un amministratore dalla pagina **Utenti**.
3. Se la password poteva essere salvata su quel dispositivo, cambiala.
