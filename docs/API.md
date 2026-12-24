# API

Base: `https://server/v1`. Tutte le richieste, tranne `/auth/login`, `/auth/refresh`, `/web/login` e `/web/password/forgot|reset`, richiedono `Authorization: Bearer TOKEN`. Le richieste GET accettano anche il cookie di sessione del sito web; tra le modifiche lo accettano solo quelle ai rifornimenti, se partite dal sito. Le rotte `/web/...` accettano solo il cookie e, per le modifiche, solo richieste partite dal sito.

Ogni richiesta riguarda solo i dati dell'utente che la fa: quelli degli altri risultano inesistenti (404).

| Metodo | Percorso | Scopo |
|---|---|---|
| POST | `/auth/login` | Accesso dell'app con email e password. Il campo si chiama `username` per le app già installate |
| POST | `/auth/refresh` | Rinnova la sessione |
| POST | `/auth/revoke` | Revoca il dispositivo corrente |
| POST | `/trips` | Crea un viaggio, in modo idempotente |
| GET | `/trips` | Elenca i viaggi |
| GET | `/trips/{id}` | Mostra un viaggio |
| POST | `/trips/{id}/samples/batch` | Invia fino a 2.000 campioni |
| POST | `/trips/{id}/finish` | Chiude il viaggio e calcola le statistiche |
| GET | `/trips/{id}/track` | Restituisce il percorso in GeoJSON |
| POST/GET | `/dtc-events` | Salva o elenca gli errori |
| POST/GET | `/fuel-logs` | Salva o elenca i rifornimenti. È obbligatoria solo la data; con due valori tra litri, prezzo al litro e spesa il terzo si calcola. Un invio ripetuto non modifica quello già salvato |
| POST | `/fuel-logs/receipt` | Legge la ricevuta PDF Enilive inviata come corpo (`application/pdf`) e restituisce data, litri, prezzo e spesa, senza salvare |
| PUT/DELETE | `/fuel-logs/{id}` | Modifica o elimina un rifornimento |
| GET | `/stats?from=&to=` | Statistiche del periodo |
| POST/GET | `/diagnostics/scans` | Salva o elenca le scansioni delle centraline fatte dal telefono |
| POST/GET | `/diagnostics/clears` | Salva o elenca i tentativi di cancellazione degli errori |
| PUT | `/diagnostics/explorations/{id}` | Crea o aggiorna un'esplorazione dei dati raggiungibili |
| POST/GET | `/diagnostics/explorations/{id}/entries` | Salva fino a 1.000 dati letti, oppure li elenca (filtro `ecu`) |
| GET | `/diagnostics/explorations` | Elenca le esplorazioni con il numero di dati |
| GET | `/stats/series?from=&to=&bucket=&tz=` | Totali per giorno, settimana o mese, nel fuso indicato (predefinito `Europe/Rome`) |
| GET | `/stats/consumption` | Litri messi e litri stimati tra un pieno e l'altro, consumo reale e fattore di correzione della stima |
| GET | `/stats/distribution?from=&to=&tz=` | Tempo per fascia di velocità e di giri, viaggi per giorno e ora |
| GET | `/trips/{id}/samples?points=` | Serie temporali del viaggio per i grafici, senza coordinate |
| POST | `/web/login` | Accesso del sito con email e password: imposta il cookie |
| GET | `/web/session` | Sessione corrente del sito |
| POST | `/web/logout` | Revoca la sessione del sito |
| POST | `/web/password` | Cambia la propria password e scollega gli altri dispositivi |
| POST | `/web/password/forgot` | Chiede il link per una nuova password: risponde sempre 204 |
| POST | `/web/password/reset` | Sceglie la nuova password con il token del link e scollega tutti i dispositivi |
| POST | `/web/email` | Cambia la propria email, con la password attuale |
| GET | `/web/devices` | Elenca i propri dispositivi |
| POST | `/web/devices/{id}/revoke` | Scollega un dispositivo; gli amministratori anche quelli degli altri |
| GET/POST | `/web/users` | Elenca o crea gli utenti (amministratori) |
| POST | `/web/users/{id}/password` | Reimposta la password e scollega i dispositivi (amministratori) |
| PUT | `/web/users/{id}/status` | Disattiva o riattiva un utente (amministratori) |
| GET | `/export` | Esporta i propri dati |
| DELETE | `/data` | Cancella i propri dati, con conferma `CANCELLA TUTTO` |

Gli invii ripetuti non creano duplicati: viaggi, errori e rifornimenti usano un UUID del client, i campioni la coppia viaggio e numero progressivo.
