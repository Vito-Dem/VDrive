# API

Base: `https://server/v1`. Tutte le richieste, tranne `/auth/pair` e `/auth/refresh`, richiedono `Authorization: Bearer TOKEN`.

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
| GET | `/export` | Esporta i dati del server |
| DELETE | `/data` | Cancella i dati, con conferma `CANCELLA TUTTO` |

Gli invii ripetuti non creano duplicati: viaggi, errori e rifornimenti usano un UUID del client, i campioni la coppia viaggio e numero progressivo.
