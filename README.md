# VDrive

App Android di prova, in sola lettura, per capire se l'avvio automatico funziona sulla tua auto. Registra:

- quando si collega e si scollega l'Uconnect;
- se e dopo quanto tempo risponde il vLinker;
- protocollo, PID supportati, giri e velocità;
- GPS, con precisione e velocità.

I dati restano nell'app finché non premi **Condividi log**. La parte OBD accetta solo una lista fissa di comandi di lettura, quindi il comando `04` non può partire. Il log contiene posizioni GPS: controllalo prima di condividerlo.

## Installazione

1. Apri questa cartella con Android Studio e attendi la sincronizzazione.
2. Sul telefono attiva Opzioni sviluppatore e Debug USB, poi collegalo al PC. Serve Android 13 o superiore.
3. Premi **Run**.

## Configurazione

1. Abbina Uconnect e vLinker nelle impostazioni Bluetooth del telefono.
2. Nell'app, completa i passaggi da 1 a 4.
3. Se Android lo propone, disattiva l'ottimizzazione batteria per l'app.

## Le 3 prove

1. **Prova manuale.** In auto, con motore acceso, premi **Prova subito**. Verifica che il vLinker risponda.
2. **Avvio automatico con app in background.** Chiudi la schermata dell'app con il tasto Home, spegni e riaccendi l'auto. Verifica che compaia `Uconnect connesso` e poi `vLinker connesso`.
3. **Comportamento del vLinker.** Ripeti dopo qualche ora. Se la connessione richiede il pulsante dell'adattatore o se cambia il suo indirizzo, si vedrà dai tentativi falliti nel log.

La prova si ferma quando l'Uconnect si scollega, oppure dopo 5 minuti di campionamento.
