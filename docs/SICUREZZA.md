# Sicurezza

## Dati protetti

I percorsi GPS rivelano abitudini e luoghi privati. Il sistema raccoglie solo dati dell'auto e della posizione, per un solo proprietario.

## Scelte principali

| Area | Protezione |
|---|---|
| OBD | Whitelist in sola lettura. I comandi non previsti non possono partire. |
| Accesso | Nessuna registrazione pubblica. Abbinamento con codice monouso. |
| Sessioni | Access token da 15 minuti e refresh token a rotazione, salvati sul server solo come hash. |
| Token rubati | Un token vecchio o sostituito blocca il dispositivo. Se una risposta si perde, il telefono può ritentare. |
| Telefono | Refresh token cifrato con Android Keystore, nessun backup automatico, solo HTTPS. |
| Trasporto | Solo HTTPS con HSTS. |
| API | Validazione stretta, limiti di dimensione e di tentativi. Documentazione disattivata in produzione. |
| Database | Non esposto a Internet. L'API non può modificare lo schema. |
| Container | Non root dove previsto dall'immagine, file system in sola lettura per l'API, privilegi rimossi. |
| Privacy | Le zone private non salvano coordinate sul telefono e quindi non arrivano al server. |
| Backup | Cifrati con AES-256. La chiave resta fuori dal repository. |
| Codice | Bandit, pip-audit, Gitleaks, Trivy e Dependabot. |

## Limiti noti

- Il database del telefono non ha una cifratura aggiuntiva: si affida alla protezione di Android e al blocco schermo.
- Il limite di tentativi è in memoria e si azzera al riavvio dell'API.
- La sicurezza del server dipende da firewall, aggiornamenti del sistema e backup.
- I dati prima dell'attivazione di una zona privata non vengono modificati.

## Se perdi il telefono

1. Revoca il dispositivo con `python -m app.cli revoke`.
2. Installa l'app sul nuovo telefono e abbinalo con un nuovo codice.
