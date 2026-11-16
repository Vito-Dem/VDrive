# Sicurezza

## Dati protetti

I percorsi GPS rivelano abitudini e luoghi privati. Il sistema raccoglie solo dati dell'auto e della posizione, per un solo proprietario.

## Scelte principali

| Area | Protezione |
|---|---|
| OBD | Whitelist: lettura dei dati, degli errori e dell'identificazione delle centraline. L'esplorazione usa solo servizi di lettura (OBD 01, 02, 06, 09; UDS 22; KWP2000 21 e 1A) e la scansione completa si ferma sotto 12,1 V per non scaricare la batteria. La cancellazione degli errori (UDS 14, KWP 14 e sessione estesa) passa solo con un permesso valido un minuto per la centralina indirizzata, creato dopo la doppia conferma; l'app controlla prima che il motore sia spento. Scrittura di configurazioni, routine, accesso protetto, reset e programmazione (2E, 2F, 31, 27, 11, 28, 85, 34–37, 3D) restano sempre bloccati. Ogni tentativo di cancellazione è registrato. |
| Accesso | Nessuna registrazione pubblica. Abbinamento con codice monouso. |
| Sessioni | Access token da 15 minuti e refresh token a rotazione, salvati sul server solo come hash. |
| Token rubati | Un token vecchio o sostituito blocca il dispositivo. Se una risposta si perde, il telefono può ritentare. |
| Sito web | Accesso con codice monouso, come il telefono. Cookie `__Host-` HttpOnly, Secure e SameSite=Strict, valido 30 giorni. Con il cookie si può solo leggere: scritture e cancellazioni richiedono il token dell'app. Login e uscita controllano anche l'origine della richiesta. CSP senza script inline. |
| Telefono | Refresh token cifrato con Android Keystore, nessun backup automatico, solo HTTPS. |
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
- La sicurezza del server dipende da firewall, aggiornamenti del sistema e backup.
- I dati prima dell'attivazione di una zona privata non vengono modificati.

## Se perdi il telefono o un PC con il sito aperto

1. Elenca i dispositivi con `python -m app.cli devices`: i browser compaiono come `Web · …`.
2. Revoca quello perso con `python -m app.cli revoke ID`.
3. Abbina il nuovo telefono o browser con un nuovo codice.
