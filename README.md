# Claude Fit

App Android personale che legge via Bluetooth LE i dati dello smartwatch **P5** (`MOYOUNG-V2`). Interfaccia in italiano, dati solo sul telefono. Internet serve solo ad "Aggiorna app".

> Non è un dispositivo medico: i valori sono indicativi.

## Funzioni (v1.1.0)

- Ricerca del "P5", anche tra i dispositivi associati; l'app ricorda quello scelto e si riconnette da sola.
- Batteria, passi, distanza, calorie.
- Battito live con grafico, min/media/max e avviso di contatto assente. La misura è attiva solo durante la sessione e continua a schermo spento.
- Storico con grafico, eliminazione con conferma, esportazione CSV.
- Diagnostica: servizi trovati e pacchetti grezzi FEE1/FEE3, con copia e condivisione.
- "Aggiorna app" (scheda Orologio): scarica da GitHub l'ultima versione e ne propone l'installazione. Si collega solo quando premi il tasto.
- **"Trova orologio": presente ma disattivato** (vedi sotto).

## Installare l'APK

1. Dal telefono, GitHub → **Releases** → ultima versione → `claude-fit.apk`.
2. Aprilo e consenti l'installazione da questa origine.
3. Su Xiaomi/HyperOS: Impostazioni → App → Claude Fit → Risparmio batteria → **Nessuna restrizione**, altrimenti il sistema può fermare le sessioni a schermo spento.
4. Se l'orologio non si collega, chiudi o scollega l'app ufficiale.

### Aggiornamenti

Ogni push su `main` con build verde pubblica una release (`build-N`) con `claude-fit.apk` e `version.properties` (numero di build, versione, SHA-256). "Aggiorna app" confronta il numero di build, scarica l'APK, ne verifica lo SHA-256 e apre l'installazione di Android. La prima volta Android chiede di consentire l'installazione da Claude Fit. Il repo deve essere pubblico. Non rinominare `android.yml`: il numero di build ripartirebbe da 1.

Tutte le build usano `keystore/claudefit-debug.keystore`, quindi una nuova versione si installa sopra la precedente. È una chiave di solo debug (password `android`), non segreta: non usarla mai per una release.

## Compilare

JDK 17 e Android SDK 36: `./gradlew testDebugUnitTest assembleDebug`

## Protocollo

| Dato | Caratteristica | Formato | Fonte |
|---|---|---|---|
| Battito | 0x2A37 | flag + 8 o 16 bit LE; bit 1-2 = contatto | specifica Bluetooth SIG |
| Batteria | 0x2A19 | 1 byte, 0-100 | specifica Bluetooth SIG |
| Passi, metri, kcal | 0xFEE1 | tre interi LE a 24 bit; eventuali byte extra ignorati | [2], [3] |
| Comandi | 0xFEE2 | `FE EA`, `0x20` + byte alto lunghezza, byte basso, comando, payload; la lunghezza include l'intestazione | [1] |
| Risposte | 0xFEE3 | stesso formato, solo registrate | [1] |

Fonti:

1. Gadgetbridge, [Moyoung Protocol](https://gadgetbridge.org/internals/specifics/moyoung-protocol/)
2. [eyadmkv/oraimo-watch6r](https://github.com/eyadmkv/oraimo-watch6r): formato FEE1 con cattura reale, usata nei test. L'autore lo definisce provvisorio.
3. [DaFitDesktop](https://arijitk.in/posts/dafit-desktop-reverse-engineering-ble-smart-bands/): stesso formato FEE1
4. [Note di kabbi su Uwatch2](https://gist.github.com/kabbi/854a541c1a32e15fb0dfa3338f4ee4a9): 0x61 = find device

Gadgetbridge è AGPL: qui sono usati solo i fatti del protocollo, nessun codice copiato.

### Perché "Trova orologio" è disattivato

Più fonti concordano sul comando `0x61`, ma il sorgente di Gadgetbridge non era leggibile durante lo sviluppo e quindi non è confermato che il payload sia vuoto. Il pacchetto previsto sarebbe `FE EA 20 05 61`. Per attivarlo: verificare `onFindDevice` in `MoyoungDeviceSupport.java` di Gadgetbridge (o catturare il traffico dell'app ufficiale), poi mettere `enabled = true` in `WatchCommand.kt`.

### Sicurezza dell'orologio

L'unico punto che scrive su una caratteristica è `GattLink.send`, che accetta solo FEE2 e solo i comandi attivi nell'allowlist. FEE5 e FEE6 non vengono mai scritte. Nella v1 l'app non invia alcun comando: attiva solo le notifiche.

## Struttura

`protocol` parser e allowlist · `ble` connessione, coda GATT, scansione, log · `data` Room e registrazione · `domain` statistiche, tratti del grafico, CSV · `service` foreground service · `update` aggiornamento da GitHub · `ui` Compose

## Da verificare sull'orologio reale

- Collegamento, riconnessione e convivenza con l'app ufficiale.
- 0x2A19 leggibile e corretto.
- Passi, distanza e calorie uguali a quelli dell'orologio (unità: metri e kcal).
- FEE1 si aggiorna da sola o serve "Aggiorna".
- Sessione lunga a schermo spento su HyperOS.
