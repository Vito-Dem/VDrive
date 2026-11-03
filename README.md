# VDrive

App Android personale per statistiche, errori e percorsi della mia auto, con backend su server proprio.

- **App:** registra OBD e GPS sul telefono, mostra dati live, viaggi, mappe OpenStreetMap, statistiche, errori e rifornimenti.
- **Backend:** FastAPI e PostgreSQL, con HTTPS, backup cifrati e test automatici.
- **OBD:** sola lettura. VDrive non cancella errori e non modifica la centralina.

Documentazione: [Windows e Cloudflare](docs/WINDOWS-CLOUDFLARE.md), [installazione](docs/INSTALLAZIONE.md), [sicurezza](docs/SICUREZZA.md), [API](docs/API.md), [piano](docs/PIANO.md).

## Installare l'app

GitHub Actions compila l'APK a ogni modifica in `android/`. Apri la build riuscita più recente in **Actions**, scarica **VDrive-apk** da **Artifacts**, estrai lo zip e installa l'APK. Serve Android 13 o superiore.

## Prima prova in auto

1. Abbina Uconnect e vLinker nelle impostazioni Bluetooth del telefono.
2. Apri VDrive e completa la configurazione.
3. Con il motore acceso, apri **Altro → Impostazioni → Prova connessione** e premi **Prova subito**.
4. Con l'app in background, spegni e riaccendi l'auto: nel log devono comparire la connessione e l'inizio del viaggio.
5. Ripeti dopo qualche ora, per capire se il vLinker richiede il pulsante o cambia indirizzo.

Il log può contenere dati tecnici dell'auto: controllalo prima di condividerlo.
