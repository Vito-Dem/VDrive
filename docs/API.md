# API

Base: `https://server/v1`. Tutte le richieste, tranne `/auth/pair`, `/auth/refresh` e `/web/login`, richiedono `Authorization: Bearer TOKEN`. Le richieste GET accettano anche il cookie di sessione del sito web.

| Metodo | Percorso | Scopo |
|---|---|---|
| POST | `/auth/pair` | Abbina un dispositivo con un codice monouso |
| POST | `/auth/refresh` | Rinnova la sessione |
| POST | `/auth/revoke` | Revoca il dispositivo corrente |
| POST | `/trips` | Crea un viaggio, in modo idempotente |
| GET | `/trips` | Elenca i viaggi |
| GET | `/trips/{id}` | Mostra un viaggio |
| POST | `/trips/{id}/samples/batch` | Invia fino a 2.000 campioni |
| POST | `/trips/{id}/finish` | Chiude il viaggio e calcola le statistiche |
| GET | `/trips/{id}/track` | Restituisce il percorso in GeoJSON |
| POST/GET | `/dtc-events` | Salva o elenca gli errori |
| POST/GET | `/fuel-logs` | Salva o elenca i rifornimenti |
| DELETE | `/fuel-logs/{id}` | Elimina un rifornimento |
| GET | `/stats?from=&to=` | Statistiche del periodo |
| POST/GET | `/diagnostics/scans` | Salva o elenca le scansioni delle centraline fatte dal telefono |
| POST/GET | `/diagnostics/clears` | Salva o elenca i tentativi di cancellazione degli errori |
| PUT | `/diagnostics/explorations/{id}` | Crea o aggiorna un'esplorazione dei dati raggiungibili |
| POST/GET | `/diagnostics/explorations/{id}/entries` | Salva fino a 1.000 dati letti, oppure li elenca (filtro `ecu`) |
| GET | `/diagnostics/explorations` | Elenca le esplorazioni con il numero di dati |
| GET | `/stats/series?from=&to=&bucket=&tz=` | Totali per giorno, settimana o mese, nel fuso indicato (predefinito `Europe/Rome`) |
| GET | `/stats/distribution?from=&to=&tz=` | Tempo per fascia di velocità e di giri, viaggi per giorno e ora |
| GET | `/trips/{id}/samples?points=` | Serie temporali del viaggio per i grafici, senza coordinate |
| POST | `/web/login` | Accesso del sito con codice monouso: imposta il cookie |
| GET | `/web/session` | Sessione corrente del sito |
| POST | `/web/logout` | Revoca la sessione del sito |
| GET | `/export` | Esporta i dati del server |
| DELETE | `/data` | Cancella i dati, con conferma `CANCELLA TUTTO` |

Gli invii ripetuti non creano duplicati: viaggi, errori e rifornimenti usano un UUID del client, i campioni la coppia viaggio e numero progressivo.
