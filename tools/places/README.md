# Notfall-Orte vorbereiten (kostenlos, für beliebig viele Nutzer)

Bisher fragt jedes Handy die öffentlichen Overpass-Server direkt ab. Diese sind oft überlastet, und bei
vielen Nutzern würde die Last weiter steigen. Darum gibt es einen zweiten Weg:

1. **Einmal im Monat** liest GitHub Actions (`.github/workflows/places.yml`) die OpenStreetMap-Weltdatei
   von [planet.openstreetmap.org](https://planet.openstreetmap.org/) (liegt bei Amazon S3, ohne
   Mengengrenze). Die Datei (~85 GB) passt nicht auf den GitHub-Server, darum wird sie gestreamt und
   in bis zu drei Durchgängen mit `osmium` gefiltert. `build_places.py` ordnet die Orte mit den
   Ländergrenzen aus `regions.json` den Ländern zu und legt pro Land eine kleine Datei `<ISO>.json.gz`
   (z.B. `CH.json.gz`) in das GitHub-Release `places`. (Geofabrik sperrt Cloud-Server, darum nicht von dort.)
2. **Die App** lädt beim Tippen auf «Notfall-Orte laden» zuerst diese eine Datei (meist unter 1 MB, ein
   einziger Abruf, Sekunden statt Minuten). Nur wenn es sie nicht gibt oder sie nicht erreichbar ist,
   fragt sie wie bisher die Overpass-Server.

Kosten: keine. GitHub Actions und Release-Downloads sind bei öffentlichen Repositories kostenlos und
ohne Mengenbegrenzung (faire Nutzung). Die Last ist ein Durchlauf pro Monat, unabhängig davon, wie viele
Leute die App nutzen.

## Einrichten

1. Öffentliches GitHub-Repository mit diesem Quellcode anlegen (ohne den Ordner `signing/`!).
2. Unter *Actions* den Workflow «places» einmal von Hand starten (*Run workflow*). Ein Durchlauf dauert
   etwa zwei bis drei Stunden. Danach läuft er jeden Monat von selbst.
3. Die Adresse in der App eintragen, z.B. in `gradle.properties`:

   ```
   placesUrl=https://github.com/<BENUTZER>/<REPO>/releases/download/places
   ```

   und die App neu bauen. Ohne diese Zeile nutzt die App nur Overpass.

## Lokal testen

```
pip install osmium            # pyosmium
sudo apt install osmium-tool  # optional, beschleunigt grosse Dateien
python3 build_places.py --input liechtenstein-latest.osm.pbf --iso LI \
    --regions ../../app/src/main/assets/maps/regions.json --out out
```

Ohne `--iso` werden die Orte allen Ländern zugeordnet (braucht `pip install shapely numpy`).
`--planet DATEI` testet den Weg über die Weltdatei mit einer beliebigen vollständigen `.osm.pbf`.
Das Ergebnis hat dasselbe Format wie eine Overpass-Antwort (`out center tags`), die App liest es mit
demselben Code.

Daten: © OpenStreetMap-Mitwirkende, ODbL.
