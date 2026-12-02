# Rucksack – Offline-Wissen für Android

Eine Android-App nach dem Vorbild von [Project NOMAD](https://github.com/Crosstalk-Solutions/project-nomad):
Wissen, Karten, Naturführer und KI auf dem Handy, ohne Internet. Oberfläche in 10 Sprachen: Deutsch, Englisch,
Chinesisch, Hindi, Spanisch, Arabisch (von rechts nach links), Französisch, Bengalisch, Portugiesisch und Russisch
(Aufklappliste in den Einstellungen; «Automatisch» folgt der Handysprache). Notfall-Handbuch und Artnamen gibt es
nur deutsch und englisch, in den weiteren Sprachen erscheinen sie englisch. Die KI antwortet in der Sprache der Frage.

| Bereich | Was es kann | Technik |
|---|---|---|
| **Wissen** | Wikipedia, Wikivoyage, Wörterbücher, Gutenberg-Bücher u.v.m. aus dem offiziellen Kiwix-Katalog herunterladen und offline lesen, inkl. Volltextsuche. Auf Wunsch im WLAN/Hotspot für andere Geräte freigeben. | [libzim/libkiwix](https://github.com/kiwix/libkiwix) (ZIM-Dateien direkt in die WebView gelesen; Kiwix-Server nur für die WLAN-Freigabe) |
| **Karte** | Länderauswahl (alle Länder der Welt, ganze Kontinente, Weltübersicht oder eigener Ausschnitt) in drei Detailstufen, eigener Standort per GPS. | [MapLibre Native](https://github.com/maplibre/maplibre-native), Kartendaten von [Protomaps](https://protomaps.com) (OpenStreetMap) |
| **Natur** | Pflanzen, Pilze und Tiere per Foto bestimmen (rund 93'000 Arten weltweit; Arten aus dem Land des Fotos bzw. des Standorts werden bevorzugt), mit Warnhinweisen zu giftigen und gefährlichen Arten und Link zum Wikipedia-Artikel. Das Ergebnis geht auf Wunsch auch an die KI. | [BioCLIP 2](https://imageomics.github.io/bioclip-2/) (Bild-Teil als ONNX, int8) über [ONNX Runtime](https://onnxruntime.ai) |
| **Suche** | Orte, Strassen, Hausnummern (nur Detailstufe «Maximal»), Geschäfte und Einrichtungen sowie Notfall-Orte suchen – komplett offline. Der Suchindex entsteht nach dem Herunterladen einer Karte einmal im Hintergrund, die Karte rund um die aktuelle Kartenmitte zuerst. Hausnummern stehen in den Karten ohne Strassennamen und werden der nächsten Strasse zugeordnet. | Vektorkacheln der Karten (eigener MVT-Leser `search/Mvt.kt`), SQLite FTS4 (`search/SearchIndex.kt`) |
| **Notfall-Orte** | Spitäler, Arztpraxen, Apotheken, Drogerien, Defibrillatoren, Rettungswachen/Feuerwehr/Polizei, Schutzräume, Bunker und Notfalltreffpunkte als Symbole auf der Karte – weltweit, pro Land oder ganzer Kontinent (grössere Länder in 5°- bzw. 10°-Teilen, eine Anfrage nach der anderen), mit den Länderkarten automatisch. Ab Zoom 12 werden alle Orte gezeigt, auch wenn sie dicht beieinander liegen. Die Symbole haben eine feste Pixeldichte, sonst wären sie auf Handys mit hoher Auflösung winzig. | OpenStreetMap: zuerst eine fertige Datei pro Land (monatlich per GitHub Actions aus Geofabrik-Auszügen erstellt, siehe `tools/places/README.md`), sonst die Overpass-API (kleine Rechtecke, Server abwechselnd, bei Überlastung weiter geteilt; nächstgelegene Länder zuerst), offline gespeichert |
| **Was lebt wo?** | Pro Land die Pflanzen, Pilze und Tiere (häufigste zuerst, gefährliche markiert), mit Kurzfiltern: Pflanzen/Pilze «giftig» und «essbar», Tiere «gefährlich» und «ungefährlich»; pro Art die Verbreitung auf der Karte, Artikel in der Bibliothek und Frage an die KI. Die KI bekommt bei Fragen wie «Welche giftigen Pflanzen gibt es in Italien?» die Artenliste als Quelle. | GBIF-Beobachtungen seit 2000 für 239 Länder, als `assets/nature/range.bin` in der App (`tools/nature/build_range.py`). Essbarkeit und zusätzliche Giftpilz-Hinweise aus Wikidata (CC0), streng gefiltert, mit Sperrliste (`tools/nature/world/edible_world.py`) |
| **Notfall-Handbuch** | 12 kurze, geprüfte Kapitel (Feuer ohne Feuerzeug, Wasser, Notsignale, Unterkühlung, Orientierung, Biwak, Erste Hilfe, Zecken, Gewitter, Schlangenbiss, Vergiftung). Immer lesbar unter «Wissen», und die KI stützt sich bei diesen Themen darauf. Die App kontaktiert nie jemanden. | `assets/notfall/handbuch.txt`, englisch `handbook_en.txt` |
| **KI** | Lokales Sprachmodell (Qwen 3.5, Gemma 4), läuft komplett auf dem Handy. Kann vor der Antwort passende Wikipedia-Artikel suchen und nennt sie als Quellen. | [llama.cpp](https://github.com/ggml-org/llama.cpp) (Stand `b12871`) über JNI |

## Wie die Offline-Karten funktionieren

Protomaps baut täglich eine Weltkarte als eine einzige PMTiles-Datei (~140 GB). Die App liest daraus
per HTTP-Range-Anfragen nur das Verzeichnis und die Kacheln des gewählten Gebiets und schreibt sie in
eine eigene, kleine PMTiles-Datei (`maps/pm/Extractor.kt`):

- Das Gebiet (Länderumriss von Natural Earth, ~3 km Puffer) wird auf ein Kachelraster gezeichnet; dank
  Hilbert-Kurve ergibt jede Rasterzelle einen zusammenhängenden Bereich von Kachelnummern.
- Nur die betroffenen Blattverzeichnisse werden geladen, gleiche Kacheln (Meer, leere Flächen) werden
  nur einmal gespeichert, benachbarte Kacheln in grossen Anfragen (bis 8 MB) parallel geholt.
- Abgebrochene Downloads werden fortgesetzt; Grundlage ist dieselbe Tagesversion der Weltkarte.

Ein kleiner Server in der App (`maps/MapTileServer.kt`, nur 127.0.0.1) liefert der Karte Stil, Schriften,
Symbole und Kacheln aus allen Dateien. Jede Detailstufe ist eine eigene Quelle, damit beim Hineinzoomen
auch weniger detaillierte Gebiete sichtbar bleiben.

Detailstufen: Übersicht (bis Zoom 10), Detailliert (bis Zoom 14, empfohlen), Maximal (bis Zoom 15, mit
jedem Gebäude und allen Geschäften, etwa doppelt so gross). Geschätzte Grössen pro Land stehen in
`assets/maps/sizes.json` (berechnet mit `SIZES=1 ./gradlew testReleaseUnitTest --tests '*SizeTableTest'`).

## Wie die Arterkennung funktioniert

BioCLIP 2 ist ein CLIP-Modell (ViT-L/14), das auf 214 Millionen Naturfotos mit Artnamen trainiert wurde.
Fotos und Artnamen landen im selben 768-dimensionalen Raum: Die App rechnet nur das Foto durch
(`nature/Encoder.kt`, ~0,3 s) und vergleicht es mit vorberechneten Vektoren aller Arten
(`assets/nature/species.emb`, int8). Häufig beobachtete Arten erhalten einen kleinen Vorsprung
(`0,5 × ln(Beobachtungen)`).

- Artenliste: alle Arten mit mindestens 5 geprüften Beobachtungen in Europa auf iNaturalist, dazu weltweit alle Pflanzen, Pilze und wirbellosen Tiere mit mindestens 200 und alle Wirbeltiere mit mindestens 100 geprüften Beobachtungen sowie eine Liste gefährlicher Arten (Skripte in `tools/nature/world/`)
  (deutsche und englische Namen von dort, ß → ss; Warnhinweise in beiden Sprachen), Synonyme über GBIF aufgelöst. Die Text-Vektoren stammen aus
  `txt_emb_species.npy` von TreeOfLife-200M; fehlende werden mit dem Text-Teil von BioCLIP 2 im gleichen
  Format berechnet. Skripte dazu in `tools/nature/`.
- Das Modell (307 MB) lädt die App von einem von drei Hugging-Face-Spiegeln, auf einen festen Stand
  fixiert und per SHA-256 geprüft. Alle drei wurden gegen das Originalmodell getestet.
- Test mit 70 Fotos von iNaturalist aus dem Jahr 2026 (nach dem Training aufgenommen):
  89 % richtig auf Platz 1, 96 % unter den ersten fünf
  (`NATURE_MODEL=… NATURE_IMAGES=… ./gradlew testDebugUnitTest --tests '*NatureTest'`).

## Wie die Downloads funktionieren

Wikipedia und Modelle lädt die App selbst (`core/SegmentedDownload.kt`), nicht über den DownloadManager
von Android: in 16-MB-Anfragen über 6–8 Verbindungen gleichzeitig. Bei Kiwix-Dateien liest sie die
Metalink-Datei (`.meta4`) mit allen Spiegelservern und einer SHA-1-Prüfsumme pro 4-MB-Stück, misst kurz
das Tempo jedes Servers und verteilt die Arbeit danach (höchstens 4 Verbindungen pro Server). Jedes Stück
wird vor dem Speichern geprüft; der Stand wird laufend gesichert, ein Abbruch kostet fast nichts.
Test: 732 MB in 13 s (55 MB/s, 5 Server gleichzeitig). Halb fertige Downloads älterer Versionen
(DownloadManager) werden beim Start übernommen und Stück für Stück geprüft.

## Bauen

Voraussetzungen: JDK 17+, Android SDK (Platform 36, Build-Tools 36), NDK `28.2.13676358`, CMake `3.31.6`.

```bash
./scripts/fetch-llama.sh          # llama.cpp nach third_party/ holen
./gradlew :app:assembleRelease    # bzw. assembleDebug
```

Signieren (optional) über Umgebungsvariablen: `RUCKSACK_KEYSTORE`, `RUCKSACK_KEYSTORE_PASSWORD`,
`RUCKSACK_KEY_ALIAS`, `RUCKSACK_KEY_PASSWORD`. Ohne Schlüssel entsteht ein unsigniertes Release-APK;
`assembleDebug` ist immer installierbar.

Auf GitHub baut `.github/workflows/build.yml` die APKs automatisch.

## Aufbau

```
app/src/main/cpp/            engine.cpp (llama.cpp-Chat mit Präfix-Cache), jni.cpp
app/src/main/java/app/rucksack/
  ai/       AiEngine (Chat + Wikipedia-Quellen), LlamaNative, Models (Empfehlungen)
  nature/   NatureEngine (Download, Bestimmung), Encoder (ONNX), SpeciesTable, Preprocess
  wiki/     WikiLibrary (ZIM-Dateien, Suche, Freigabe), ZimWeb (Artikel an die WebView), KiwixCatalog, TextTools
  maps/     OfflineMaps (Offline-Gebiete)
  core/     Downloads, SegmentedDownload (mehrere Verbindungen/Server), Metalink, Storage,
            Lang (Sprache; Texte stehen als tr("Deutsch", "English") direkt im Code, die weiteren Sprachen
            in assets/i18n/<code>.json mit dem englischen Text als Schlüssel, Platzhalter {0} {1} …), AppSettings
  ui/       Compose-Oberfläche (Start, Wissen, Karte, Natur, KI), Settings, GuideView (Handbuch), Consent
tools/nature/                Skripte für Artenliste und Tests der Arterkennung (Python)
```

Speicherorte auf dem Handy: `Android/data/app.rucksack/files/zim` und `…/models`.
Man kann dort auch selbst ZIM- oder GGUF-Dateien hineinkopieren (z.B. per USB vom PC).

Wichtig: Beim Deinstallieren der App löscht Android diese Ordner mit. Updates also immer
über die neue APK installieren (gleicher Signierschlüssel), nicht vorher deinstallieren.

## Lizenz

GPL-3.0 (wegen libkiwix). Bestandteile: libkiwix/libzim (GPL-3.0), llama.cpp (MIT),
MapLibre Native (BSD-2), Kartendaten © OpenStreetMap-Mitwirkende (ODbL) über Protomaps,
Kartenstil @protomaps/basemaps (BSD-3), Schriften Noto Sans (OFL), Symbole (MIT, tangrams/icons),
Ländergrenzen Natural Earth (gemeinfrei),
Modelle Qwen 3.5 und Gemma 4 (Apache-2.0), BioCLIP 2 (MIT, Imageomics Institute),
ONNX Runtime (MIT), Artnamen von iNaturalist und GBIF.
