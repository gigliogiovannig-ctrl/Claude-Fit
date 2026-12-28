# Claude Fit

App Android personale che legge via Bluetooth LE i dati dello smartwatch **P5** (`MOYOUNG-V2`). Interfaccia in italiano, dati solo sul telefono. Internet serve solo ad "Aggiorna app".

> Non è un dispositivo medico: i valori sono indicativi.

## Funzioni (v1.9.0)

- Ricerca del "P5", anche tra i dispositivi associati; l'app ricorda quello scelto e si riconnette da sola.
- **Cosa collegare** (scheda Orologio): un interruttore per ogni misura, per ogni tipo di notifica e per l'audio (vedi sotto).
- Notifiche e chiamate del telefono sull'orologio, solo quelle selezionate.
- Batteria, passi, distanza, calorie.
- Cinque sezioni: **Battito, Saturazione, Stress, Sonno, Confronto**.
- Battito, Saturazione e Stress: **"Misura ora"** avvia la misura sull'orologio e salva il risultato; sotto ci sono il grafico di oggi, la settimana (ultimi 7 giorni) e il mese (ultimi 30), con min/media/max.
- **Saturazione automatica**: Claude Fit la misura ogni 30 minuti (all'ora e alla mezza, con qualche minuto di tolleranza), anche di notte, e salva il valore. Serve l'orologio al polso e collegato; una notifica fissa tiene attiva l'app. Si salta durante una sessione di battito. Si spegne in "Cosa collegare". Dopo un riavvio del telefono o un aggiornamento, apri l'app una volta.
- **Sonno**: le ore dormite nella settimana e nel mese; toccando una colonna si aprono sotto il grafico fasi e durate di quella notte, toccandola di nuovo si chiudono.
- **Confronto**: battito, saturazione e stress uno sopra l'altro sullo stesso asse del tempo (oggi, settimana, mese). Toccando si leggono i tre valori dello stesso momento; ogni misura ha la propria scala.
- **Dati passati dell'orologio**: l'app li copia sul telefono da sola quando si collega o la apri (al massimo ogni 10 minuti), poi ogni ora finché resta collegata; oppure con "Aggiorna storico". L'orologio conserva saturazione e stress di oggi e ieri; battito e sonno per 2 giorni e 3 notti, o per 7 giorni sui modelli recenti. Le misure automatiche vanno attivate sull'orologio.
- Sessioni di battito in continuo (in fondo a Battito): grafico live, eliminazione con conferma, esportazione CSV. Continuano a schermo spento.
- Diagnostica (in fondo a Orologio): servizi trovati e pacchetti grezzi FEE1/FEE3, con copia e condivisione.
- "Aggiorna app" (scheda Orologio): scarica da GitHub l'ultima versione e ne propone l'installazione. Si collega solo quando premi il tasto.
- **"Trova orologio"** (scheda Orologio): fa vibrare l'orologio, se è collegato.

## Installare l'APK

1. Dal telefono, GitHub → **Releases** → ultima versione → `claude-fit.apk`.
2. Aprilo e consenti l'installazione da questa origine.
3. Su Xiaomi/HyperOS: Impostazioni → App → Claude Fit → Risparmio batteria → **Nessuna restrizione**, altrimenti il sistema può fermare le sessioni a schermo spento.
4. Se l'orologio non si collega, chiudi o scollega l'app ufficiale.

### Cosa collegare

- **Misure**: accese all'inizio. Quelle spente non vengono né lette né avviate; i dati già salvati restano.
- **Notifiche**: spente all'inizio. Serve l'accesso alle notifiche; se Android lo blocca: Info app → ⋮ → "Consenti impostazioni con limitazioni". Le notifiche silenziose e quelle fermate da "Non disturbare" non partono. Il testo va solo all'orologio: non è salvato né scritto nella Diagnostica.
- **Audio**: spento all'inizio. L'audio usa il Bluetooth classico, separato dal collegamento BLE. Android non permette a un'app di vietarlo per sempre: Claude Fit lo scollega ogni volta che si collega, anche ad app chiusa, quindi per un istante può risultare attivo. Dopo 5 tentativi in 10 minuti si ferma e avvisa. In alternativa: impostazioni Bluetooth → P5 → disattiva "Audio multimediale" e "Chiamate".
- Su Xiaomi/HyperOS attiva anche **Avvio automatico** per Claude Fit, altrimenti ad app chiusa notifiche e distacco dell'audio possono fermarsi.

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
| Risposte | 0xFEE3 | stesso formato, divise in più notifiche; ripetono comando e payload della richiesta | [1], [5] |

Letture dello storico (comando e payload, inviati su FEE2):

| Dato | Richiesta | Risposta dopo il payload ripetuto | Fonte |
|---|---|---|---|
| Battito automatico | `35 n`, n = 0-3 oggi, 4-7 ieri | 72 byte, uno ogni 5 minuti | [2] con cattura reale, [5], [6] |
| Saturazione automatica | `3C n`, come il battito | 72 byte, uno ogni 5 minuti | [5], [7] |
| Saturazione, ultime 24 ore | `3E n`, n = 0-19, solo se `3C` non dà valori | 72 byte, uno al minuto; quelli dopo l'ora attuale sono di ieri | [5] |
| Misura automatica attiva? | `2F` battito, `8E` saturazione, senza payload | intervallo, 0 = spenta | [5]; `2F` anche [6] |
| Ultime misure singole | `AB 00` battito, `AB 02` saturazione | 1 byte ignoto, poi valore + 4 byte di secondi LE | [5]; `AB 02` anche [2] |
| Stress automatico | `B9 11 03 g`, g = 0 oggi, 1 ieri | un byte ogni 30 minuti | [2], [5] |
| Ultime misure di stress | `B9 11 02` | 1 byte ignoto, poi valore + 4 byte di secondi LE | [2], [5] |
| Sonno, ultima notte | `32` senza payload | per ogni fase: tipo, ora e minuto di inizio | [2], [6], [8] |
| Sonno, notti precedenti | `33 03` la scorsa, `33 04` quella prima | come sopra | [2], [6], [8] |
| Sonno, 7 notti (modelli recenti) | `B6 01 g`, g = 0-6 giorni fa | 2 byte LE per fase: tipo nei bit 0-3, ora 4-9, minuto 10-15 | [5] |
| Battito, 7 giorni (modelli recenti) | `B6 02 g n`, n = 0-3 | 72 byte, uno ogni 5 minuti | [5] |
| Saturazione, 7 giorni (modelli recenti) | `B6 07 g`, g = 0-6 giorni fa | 48 valori, uno ogni 30 minuti | [7] |
| Saturazione di oggi (modelli recenti) | `B6 0A 00`, solo se `B6 07` non dà valori | 48 o 288 valori | [7] |

`B6 01` e `B6 02` sono confermati da una cattura del P5 (firmware MOY-XGA2-2.0.4), che invece non risponde a `35`, `3C` e `3E`. Per `B6 07` e `B6 0A` la documentazione [7] dà sottocomando, giorni, intervallo e numero di valori, ma non i byte: la posizione del giorno e dei valori è dedotta da `B6 01` e `B6 02`, e una risposta di altra lunghezza viene scartata e segnalata. Sono letture: se l'orologio non risponde, l'app prosegue con le altre. Dopo il collegamento l'app chiede un MTU di 512 byte [5], [8].

Notifiche (comando `0x41`, su FEE2):

| Dato | Payload | Fonte |
|---|---|---|
| Notifica | tipo, poi testo UTF-8 `mittente:messaggio` (1 SMS, 4 Facebook, 6 Instagram, 8 WhatsApp, 11 altro) | [8], [9] |
| Chiamata in arrivo | `00`, poi il nome | [9] |
| Fine chiamata | `FF` | [4], [9] |

I pacchetti più lunghi di MTU − 3 byte partono in più scritture di fila [9]. Il testo è limitato a 240 byte.

Misure (partono premendo "Misura ora"; la saturazione anche ogni 30 minuti, se attiva):

| Dato | Avvio | Arresto | Risultato | Fonte |
|---|---|---|---|---|
| Battito | `6D 00` | `6D FF` | `6D` + bpm; alcuni modelli mandano invece il battito su 0x2A37 | [6], [8] |
| Saturazione | `6B 00` | `6B FF` | `6B` + percentuale, dopo circa 75 secondi | [2], [6], [8] |
| Stress | `B9 01 00 00` | non documentato: finisce da solo | `B9 11 00` + indice | [2]; risultato anche [8] |

I valori 0 e 255 non sono misure e vengono ignorati. L'arresto si invia solo se la misura è annullata o scade prima del risultato, o se il battito è arrivato da 0x2A37. [2] usa `6D 01` per avviare il battito, ma lo indica come da confermare. Nessuna fonte pubblica una cattura reale di queste misure.

Fasi del sonno: 0 sveglio, 1 leggero, 2 profondo, 3 REM. Ogni fase finisce dove inizia la successiva; la notte cambia alle 20:00 [7], [8]. Nessuna fonte pubblica una cattura reale di queste risposte.

I secondi contano l'ora locale dell'orologio come se fosse GMT+8. Il valore 0 significa "nessuna misura". Il byte alto della lunghezza è `0x10` finché non viene negoziato un MTU maggiore, poi `0x20` + byte alto.

Fonti:

1. Gadgetbridge, [Moyoung Protocol](https://gadgetbridge.org/internals/specifics/moyoung-protocol/)
2. [eyadmkv/oraimo-watch6r](https://github.com/eyadmkv/oraimo-watch6r): formato FEE1 con cattura reale, usata nei test. L'autore lo definisce provvisorio.
3. [DaFitDesktop](https://arijitk.in/posts/dafit-desktop-reverse-engineering-ble-smart-bands/): stesso formato FEE1
4. [Note di kabbi su Uwatch2](https://gist.github.com/kabbi/854a541c1a32e15fb0dfa3338f4ee4a9): 0x61 = find device

5. [Vestcodes/blerivo](https://github.com/Vestcodes/blerivo) (Apache-2.0): storico, intestazioni, orario
6. [jphein/moyoung-watch](https://github.com/jphein/moyoung-watch) (AGPL): battito ogni 5 minuti e misure a richiesta
7. [SDK Android di MO YOUNG](https://github.com/moyoung-dev/watch-sdk-android): `0x3C`, `B6 07`, `B6 0A` e durata dello storico ([guida](https://moyoung-dev.github.io/watch-sdk-android/))
8. Gadgetbridge, `FetchDataOperation.java`, `MoyoungConstants.java` e `MoyoungDeviceSupport.java`, letti da un [fork su GitHub](https://github.com/pschmitt/Gadgetbridge): sonno, cambio di notte e misure a richiesta
9. Gadgetbridge, `MoyoungDeviceSupport.java` e `MoyoungPacketOut.java`, dallo stesso fork: notifiche e chiamate
10. AOSP, [`BluetoothA2dp`](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothA2dp.java) e `BluetoothHeadset`: `disconnect` richiede solo `BLUETOOTH_CONNECT` ed è consentito alle app nelle liste non-SDK di Android 14, 15 e 16

Gadgetbridge e moyoung-watch sono AGPL: qui sono usati solo i fatti del protocollo, nessun codice copiato.

### Trova orologio

`61` senza payload, su FEE2: `FE EA 20 05 61`. Confermato da [4], [6] e dal sorgente di Gadgetbridge [8], secondo cui l'orologio vibra tre volte e si ferma da solo. Funziona solo con l'orologio collegato.

### Sicurezza dell'orologio

L'unico punto che scrive su una caratteristica è `GattLink.send`, che accetta solo FEE2 e solo i comandi attivi nell'allowlist. FEE5 e FEE6 non vengono mai scritte. L'app invia solo le letture dello storico, le misure a richiesta, le notifiche e "Trova orologio" elencati sopra. Non cambia impostazioni.

## Struttura

`protocol` parser e allowlist · `ble` connessione, coda GATT, scansione, log · `data` Room e registrazione · `domain` statistiche, tratti del grafico, CSV · `service` foreground service · `update` aggiornamento da GitHub · `ui` Compose

## Da verificare sull'orologio reale

- Collegamento, riconnessione e convivenza con l'app ufficiale.
- 0x2A19 leggibile e corretto.
- Passi, distanza e calorie uguali a quelli dell'orologio (unità: metri e kcal).
- FEE1 si aggiorna da sola o serve "Aggiorna".
- "Misura ora" per battito, saturazione e stress: se l'orologio parte, quanto impiega e se il valore coincide.
- Sessione lunga a schermo spento su HyperOS.
- Storico: a quali letture risponde il P5 (riga "Risposte storico" in Diagnostica) e se valori e orari coincidono con l'orologio.
- Saturazione automatica: se continua tutta la notte su HyperOS e se lo schermo dell'orologio si accende.
- "Trova orologio": se il P5 vibra e si ferma da solo.
- Notifiche: arrivo, icona giusta, accenti, testi lunghi, fine della chiamata.
- Audio: distacco di multimediale e chiamate su HyperOS, anche ad app chiusa, e nome del dispositivo audio del P5.
- Sonno: durate, data della notte e orario del risveglio uguali a quelli dell'orologio.
