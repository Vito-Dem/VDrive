# VDrive

App Android personale per statistiche, errori e percorsi della mia auto, con backend su server proprio. Il piano completo è in [docs/PIANO.md](docs/PIANO.md).

## Stato

Fase 1: interfaccia con **dati di esempio**. Home, Live, Viaggi, Statistiche, Diagnosi e Rifornimenti non leggono ancora dall'auto.

Il lato OBD è in sola lettura: una whitelist impedisce comandi come `04`.

## APK

GitHub Actions compila l'APK a ogni modifica in `android/`. Apri la build riuscita più recente in **Actions**, scarica **VDrive-apk** da **Artifacts**, estrai lo zip e installa l'APK. Serve Android 13 o superiore.

## Prova connessione

Da **Altro → Impostazioni → Apri prova connessione**:

1. Abbina Uconnect e vLinker nelle impostazioni Bluetooth del telefono.
2. Completa i passaggi da 1 a 4.
3. Con il motore acceso, premi **Prova subito** e verifica che il vLinker risponda.
4. Con l'app in background, spegni e riaccendi l'auto: nel log devono comparire `Uconnect connesso` e poi `vLinker connesso`.
5. Ripeti dopo qualche ora. Se serve il pulsante dell'adattatore o cambia il suo indirizzo, si vedrà dai tentativi falliti.

Il log contiene posizioni GPS: controllalo prima di condividerlo.
