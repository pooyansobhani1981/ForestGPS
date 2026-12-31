# ForestGPS 🌲

Free, open-source Android GPS for forestry fieldwork, by **Pooyan Sobhani**.
A phone replacement for a Garmin eTrex Vista: UTM X/Y, true-north compass, waypoints, GoTo, tracks, walked-area mapping — and, since v2.3, downloadable **offline maps with a topographic layer**.

**Download:** [ForestGPS-v2.3.apk](https://github.com/pooyansobhani1981/ForestGPS/releases/download/v2.3/ForestGPS-v2.3.apk) · Project page: https://pooyansobhani1981.github.io/forestgps.html

## What it does (v2.3)
- Live GNSS position (GPS + Galileo + GLONASS + BeiDou where supported): latitude/longitude, **UTM zone, X (easting), Y (northing)** computed on-device (WGS84), altitude, colour-coded accuracy, speed, bearing, and an explicit satellite line — "🛰 Connected to N satellites (M seen)" with per-constellation counts.
- **Real offline compass** showing **true north** (magnetic declination applied on-device), beside the UTM block (left in Persian/RTL), with calibration hint when sensor accuracy is low. Same heading drives the GoTo arrow.
- **Offline maps (new):** while you have internet, download a region once — "Rome + Prima Porta" or "around me" (3 / 6 / 12 km). Vector map data from **OpenFreeMap** (© OpenStreetMap contributors · OpenFreeMap · © OpenMapTiles), whose terms expressly allow user-started offline downloads. In the forest the map works with no internet: live position with accuracy circle and heading, named waypoints, tracks and areas on the map, pan, pinch/+− zoom, "Follow me".
- **Topographic layer (new):** elevation data from **Terrain Tiles (Mapzen) on AWS Open Data**. Contour lines every **10 m**, bold and labelled every **50 m**, with hillshade, drawn on-device over the street map; elevation at your position from the terrain model. One clear orange download button directly under the map; the layer switches itself on after download.
- **Waypoints** (named, typed), **30-second averaged point**, **GoTo** arrow with distance/bearing/ETA, **track recording**.
- **Area mode:** walk the boundary, close it, get live m²/hectares + perimeter and a UTM-grid boundary map (PNG export 1600×2000).
- **Export** GPX (waypoints, tracks, closed area polygon) and CSV with UTM columns — ready for QGIS and forest field forms.
- English / فارسی / Italiano, big glove-friendly buttons, screen stays on.

## Internet — honest and limited
Since v2 the app holds the internet permission, used **only** for map/topography downloads that you start yourself. GPS positioning is fully offline (airplane mode with Location on works), your location is never uploaded, and there is no account. The map server only sees which map squares were requested.

## Field test — Rome, 31 December 2026
Outdoors in Prima Porta: fix at **±2 m**, connected to **29–33 satellites** (48 seen; GPS · Galileo · GLONASS · BeiDou), offline topographic map with contours working while moving, elevation readout changing with position. Earlier tests: Piazza del Popolo GoTo arrival at 3 m, walked area 1.113 ha; first area test 278 m² at ±2–4 m with 32 satellites.

## Accuracy — honest limits
Under a closed forest canopy a phone is typically accurate to **3–10 m**, sometimes worse; centimetre accuracy needs a separate RTK receiver. The terrain model is about 19 m per pixel with several-metre elevation error — excellent for reading slope, valleys and ridges, not an official topographic survey. Phone GPS altitude and model elevation can differ noticeably; contour lines are the reference for relief.

## Install
Download `ForestGPS-v2.3.apk`, tap it on an Android phone (8.0+), allow "install from this source" if asked, allow precise location, turn on Location/GPS. Installs over earlier versions, keeping waypoints/tracks/areas. Then, on Wi-Fi, download your map + topography region once.

## Build
No Gradle. JDK 17 + Android build-tools 34 + platform android-34 under `tools/`: `bash build.sh`.

## Licence
MIT © Pooyan Sobhani. Map data © OpenStreetMap contributors, OpenFreeMap, © OpenMapTiles; terrain: Mapzen/AWS Open Data.

---

# ForestGPS 🌲 (Italiano)

GPS Android gratuito e open source per il lavoro forestale in campo, di **Pooyan Sobhani**: coordinate UTM X/Y, bussola con nord vero, waypoint, GoTo, tracce, rilievo di aree percorse a piedi — e, dalla v2.3, **mappe offline scaricabili con livello topografico**.

**Download:** [ForestGPS-v2.3.apk](https://github.com/pooyansobhani1981/ForestGPS/releases/download/v2.3/ForestGPS-v2.3.apk) · Pagina del progetto: https://pooyansobhani1981.github.io/forestgps.html

## Cosa fa (v2.3)
- Posizione GNSS in tempo reale (GPS + Galileo + GLONASS + BeiDou): latitudine/longitudine, **zona UTM, X, Y** calcolati sul telefono (WGS84), quota, precisione a colori, velocità, direzione e conteggio esplicito dei satelliti connessi/visti, per costellazione.
- **Bussola offline con nord vero** (declinazione magnetica applicata sul dispositivo), accanto al blocco UTM.
- **Mappe offline (nuovo):** con internet si scarica una regione una sola volta — "Roma + Prima Porta" oppure "intorno a me" (3 / 6 / 12 km). Dati vettoriali **OpenFreeMap** (© OpenStreetMap contributors · OpenFreeMap · © OpenMapTiles), le cui condizioni consentono espressamente i download offline avviati dall'utente. Nel bosco la mappa funziona senza internet: posizione in tempo reale con cerchio di precisione e direzione, waypoint con nome, tracce e aree sulla mappa, zoom e "Seguimi".
- **Livello topografico (nuovo):** dati altimetrici **Terrain Tiles (Mapzen) su AWS Open Data**. Curve di livello ogni **10 m**, in grassetto e numerate ogni **50 m**, con ombreggiatura del rilievo, disegnate sul telefono sopra la mappa stradale; quota della posizione dal modello del terreno. Pulsante arancione di download subito sotto la mappa; il livello si attiva da solo dopo il download.
- **Waypoint** con nome e tipo, **punto mediato di 30 secondi**, **GoTo** con freccia/distanza/direzione, **registrazione tracce**.
- **Modalità area:** si percorre il confine, si chiude e si ottengono m²/ettari + perimetro e mappa del confine con griglia UTM (export PNG 1600×2000).
- **Export** GPX e CSV con colonne UTM, pronti per QGIS e schede forestali.
- English / فارسی / Italiano, pulsanti grandi adatti ai guanti, schermo sempre acceso.

## Internet — onesto e limitato
Dalla v2 l'app ha il permesso internet, usato **solo** per i download di mappa/topografia avviati dall'utente. Il posizionamento GPS è completamente offline, la posizione non viene mai inviata e non serve nessun account.

## Test sul campo — Roma, 31 dicembre 2026
All'aperto a Prima Porta: fix a **±2 m**, **29–33 satelliti** connessi (48 visti), mappa topografica offline con curve di livello funzionante in movimento. Test precedenti: GoTo a Piazza del Popolo con arrivo a 3 m, area percorsa di 1,113 ha.

## Limiti onesti
Sotto chioma forestale chiusa un telefono è tipicamente preciso entro **3–10 m**; la precisione centimetrica richiede un ricevitore RTK. Il modello del terreno ha pixel di circa 19 m ed errore altimetrico di alcuni metri: ottimo per leggere pendenze, valli e creste, non è un rilievo topografico ufficiale.

## Installazione
Scarica `ForestGPS-v2.3.apk`, toccalo su un telefono Android (8.0+), consenti l'installazione da questa fonte se richiesto, consenti la posizione precisa e attiva la localizzazione. Si installa sopra le versioni precedenti mantenendo i dati. Poi, in Wi-Fi, scarica una volta mappa e topografia della tua zona.

## Licenza
MIT © Pooyan Sobhani. Dati mappa © OpenStreetMap contributors, OpenFreeMap, © OpenMapTiles; terreno: Mapzen/AWS Open Data.
