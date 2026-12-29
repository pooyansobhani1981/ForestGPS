# ForestGPS 🌲🧭

**Free, open-source, fully offline Android GPS for forestry fieldwork** — by [Pooyan Sobhani](https://pooyansobhani1981.github.io/).

In the forest there is no internet — only satellites. For years I carried a Garmin eTrex Vista handheld to find the X and Y of every plot and tree. Those units are costly and hard to obtain, so I built ForestGPS: the phone already in your pocket does that work — offline, free and open source.

📄 Project page: https://pooyansobhani1981.github.io/forestgps.html
🌳 Companion app: [TreeMeasure](https://github.com/pooyansobhani1981/TreeMeasure) — free offline tree height, diameter and volume measurement.

## Download

Download **ForestGPS-v1.5.apk** from the [Releases](../../releases) page, copy it to an Android phone (Android 8.0+), tap the file, allow "install from this source" if Android asks, then allow **precise location** when the app asks. Turn on Location/GPS; the first fix under open sky can take a minute.

## Features (v1.5)

- **Live position, honestly shown** — UTM zone, X (easting) and Y (northing) in large type, computed on the phone (WGS84), with latitude/longitude, altitude, speed and bearing.
- **Accuracy in metres, colour-coded** — green up to ±10 m, yellow to ±30 m, red beyond, so a poor fix is never mistaken for a good one. If the position still comes from the network while GPS is acquiring, the app says so plainly.
- **Satellites, clearly counted** — "🛰 Connected to N satellites (M seen)" with the connected count for each constellation: GPS, Galileo, GLONASS, BeiDou (where the phone supports them).
- **Real offline compass** beside the UTM block (right in EN/IT, left in FA) — shiny dial, red north needle, degree ticks, heading readout in degrees and cardinal name. Magnetic declination is applied offline, so it shows **true north**. Figure-8 calibration hint when sensor accuracy is low.
- **Named waypoints, unlimited** — save a tree, plot corner, spring, camp or hazard with one tap, its type, UTM coordinates, altitude and accuracy.
- **Averaged point (30 seconds)** — stand still at a plot corner while fixes are averaged, weighted by accuracy, for a better point.
- **GoTo** — tap a saved point and follow a large rotating arrow with distance, bearing and rough arrival time — simpler and clearer than the old handheld GoTo.
- **Track recording** — record your route with distance, duration and point count, then name and save it.
- **Walk an area, close it, map it** — start at one point, walk the boundary (even for an hour), then finish: ForestGPS closes the polygon back to the start and draws its map. Live elapsed time, distance, area in m² and hectares, and closed perimeter while walking; pause, resume or cancel at any time.
- **Topographic-style boundary map** — UTM grid with coordinate labels, north arrow, scale bar, start marker and named waypoints inside; exportable as a large PNG image (1600×2000).
- **Export for QGIS and field forms** — waypoints, tracks and closed areas as GPX; CSV with UTM columns and an area summary.
- **Three languages** — English, Persian (فارسی) and Italian interface, large high-contrast glove-friendly buttons, screen stays on while you work.
- **Fully offline** — no account, **no internet permission at all**, nothing is sent anywhere. Satellite positioning needs no internet: airplane mode with Location on still works and saves battery.

## Field test — Rome, 29 December 2026

In the first outdoor test in Rome, ForestGPS held a GPS fix at **±2–4 m** accuracy under open sky, connected to **32 satellites of 49 seen** across GPS, Galileo, GLONASS and BeiDou, and closed a walked area of **278 m² (0.028 ha)** with a 104 m perimeter, rendering its UTM-grid boundary map on the phone.

## Honest limits

- Under a closed forest canopy a phone is typically accurate to **3–10 m**, sometimes worse — the same physics as a handheld Garmin, whose advantage was the rugged body and AA batteries, not magic accuracy. Centimetre accuracy would need a separate RTK receiver.
- The boundary map is drawn from your walked boundary with a UTM grid; it is **not an official topographic survey**.
- **Offline map tiles are not included yet** — planned for a future version.
- Area accuracy follows boundary GPS accuracy: walk slowly at corners and pause there a few seconds.

## Build from source

No Gradle needed. You need JDK 17, Android build-tools 34 and platform android-34 placed under `tools/` (`tools/jdk17`, `tools/sdk/build-tools/34.0.0`, `tools/sdk/platforms/android-34`), then:

```bash
bash build.sh
```

This compiles the single-activity Java app with `javac` + `d8` + `aapt2`, aligns and debug-signs the APK. Package: `org.pooyansobhani.forestgps`, min Android 8.0 (API 26), target 34.

## Licence

MIT © 2026 Pooyan Sobhani — free to use, copy and improve. See [LICENSE](LICENSE).

---

# ForestGPS — Italiano 🇮🇹

**GPS Android gratuito, open source e completamente offline per il lavoro forestale sul campo** — di [Pooyan Sobhani](https://pooyansobhani1981.github.io/).

In foresta non c'è internet — solo satelliti. Per anni ho portato un Garmin eTrex Vista per trovare X e Y di ogni parcella e albero. Quegli strumenti sono costosi e difficili da ottenere, così ho creato ForestGPS: il telefono in tasca fa quel lavoro — offline, gratis e open source.

📄 Pagina del progetto: https://pooyansobhani1981.github.io/forestgps.html
🌳 App compagna: [TreeMeasure](https://github.com/pooyansobhani1981/TreeMeasure)

## Download

Scarica **ForestGPS-v1.5.apk** dalla pagina [Releases](../../releases), copialo su un telefono Android (8.0+), tocca il file, consenti "installa da questa fonte" se Android lo chiede, poi consenti la **posizione precisa**. Attiva Posizione/GPS; il primo fix a cielo aperto può richiedere un minuto.

## Funzioni (v1.5)

- **Posizione in tempo reale** — zona UTM, X e Y in caratteri grandi, calcolati sul telefono (WGS84), con latitudine/longitudine, altitudine, velocità e direzione.
- **Precisione in metri, a colori** — verde fino a ±10 m, giallo fino a ±30 m, rosso oltre. Se la posizione viene ancora dalla rete mentre il GPS acquisisce, l'app lo dice chiaramente.
- **Satelliti contati chiaramente** — "🛰 Collegato a N satelliti (M visti)" con il conteggio per costellazione: GPS, Galileo, GLONASS, BeiDou.
- **Bussola offline vera** accanto al blocco UTM — quadrante lucido, ago nord rosso, lettura della direzione in gradi. Declinazione magnetica applicata offline: mostra il **nord vero**.
- **Punti nominati illimitati** — albero, angolo di parcella, sorgente, campo o pericolo, con tipo, coordinate UTM, altitudine e precisione.
- **Punto mediato (30 secondi)** per un punto migliore agli angoli delle parcelle.
- **GoTo** — tocca un punto salvato e segui una grande freccia rotante con distanza e direzione.
- **Registrazione traccia** con distanza, durata e numero di punti.
- **Cammina un'area, chiudila, mappala** — parti da un punto, cammina il confine (anche per un'ora), poi chiudi: ForestGPS chiude il poligono e disegna la mappa. Area in m² ed ettari e perimetro in tempo reale; pausa e ripresa incluse.
- **Mappa del confine in stile topografico** — griglia UTM con coordinate, freccia del nord, scala, esportabile come immagine PNG grande.
- **Esportazione per QGIS** — GPX e CSV con colonne UTM e riepilogo delle aree.
- **Tre lingue** — inglese, persiano e italiano; pulsanti grandi e ad alto contrasto.
- **Completamente offline** — nessun account, **nessun permesso internet**, niente viene inviato da nessuna parte.

## Test sul campo — Roma, 29 dicembre 2026

Primo test all'aperto a Roma: fix GPS con precisione **±2–4 m** a cielo aperto, **32 satelliti collegati su 49 visti** (GPS, Galileo, GLONASS, BeiDou) e un'area camminata chiusa di **278 m² (0,028 ha)** con perimetro di 104 m, con mappa a griglia UTM disegnata sul telefono.

## Limiti onesti

- Sotto una chioma forestale chiusa un telefono è tipicamente preciso a **3–10 m**, a volte peggio — la stessa fisica di un Garmin palmare. La precisione centimetrica richiederebbe un ricevitore RTK separato.
- La mappa del confine è disegnata dal confine camminato con griglia UTM; **non è un rilievo topografico ufficiale**.
- **Le mappe offline non sono ancora incluse** — previste in una versione futura.

## Licenza

MIT © 2026 Pooyan Sobhani — libero di usare, copiare e migliorare. Vedi [LICENSE](LICENSE).
