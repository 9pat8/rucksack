# Rucksack – offline knowledge for Android

An Android app inspired by [Project NOMAD](https://github.com/Crosstalk-Solutions/project-nomad): reference works,
maps, a nature guide and AI on your phone, without internet. The interface is available in 10 languages: English,
German, Chinese, Hindi, Spanish, Arabic (right to left), French, Bengali, Portuguese and Russian (drop-down list in
the settings; "Automatic" follows the phone's language). The emergency handbook and species names exist in English
and German only; the other languages show them in English. The AI answers in the language of the question.

**Everything stays on the device.** The app never contacts anyone and sends no data – no emergency calls, no
messages, no tracking. The internet is only used for downloads that you start yourself.

## Download

Get the APK from [Releases](https://github.com/9pat8/rucksack/releases/latest) and install it on your phone
(Android 10 or newer, 64-bit ARM – practically every phone from the last years; Android asks once whether your browser may install apps). To be notified about updates
automatically, add this repository to [Obtainium](https://github.com/ImranR98/Obtainium). Always install updates
over the existing app – uninstalling first deletes your downloaded maps and libraries.

## Features

| Area | What it does | Technology |
|---|---|---|
| **Knowledge** | Download Wikipedia, Wikivoyage, dictionaries, Gutenberg books and much more from the official Kiwix catalog and read them offline, including full-text search. Optionally share them over Wi-Fi or hotspot with other devices. | [libzim/libkiwix](https://github.com/kiwix/libkiwix) (ZIM files read directly into the WebView; the Kiwix server is only used for Wi-Fi sharing) |
| **Map** | Choose countries (every country in the world, whole continents, a world overview or a custom area) in three detail levels; your own location via GPS. | [MapLibre Native](https://github.com/maplibre/maplibre-native), map data from [Protomaps](https://protomaps.com) (OpenStreetMap) |
| **Nature** | Identify plants, fungi and animals by photo (about 93,000 species worldwide; species from the country of the photo or your location are preferred), with warnings for poisonous and dangerous species and a link to the Wikipedia article. The result can also be passed to the AI. | [BioCLIP 2](https://imageomics.github.io/bioclip-2/) (image encoder as ONNX, int8) via [ONNX Runtime](https://onnxruntime.ai) |
| **Search** | Search places, streets, house numbers (detail level "Maximum" only), shops and facilities as well as emergency places – completely offline. The search index is built once in the background after a map download, starting with the map around the current view. House numbers are stored in the maps without street names and are assigned to the nearest street. | Vector tiles of the maps (own MVT reader `search/Mvt.kt`), SQLite FTS4 (`search/SearchIndex.kt`) |
| **Emergency places** | Hospitals, doctors, pharmacies, drugstores, defibrillators, ambulance/fire/police stations, shelters, bunkers and emergency meeting points as symbols on the map – worldwide, per country or whole continent, loaded automatically with the country maps. From zoom 12 all places are shown, even when close together. | OpenStreetMap: first a ready-made file per country (built monthly with GitHub Actions from the OSM planet file, see [`tools/places/README.md`](tools/places/README.md)), otherwise the Overpass API (small boxes, alternating servers, split further when overloaded; nearest countries first); stored offline |
| **What lives where?** | Plants, fungi and animals per country (most common first, dangerous ones marked), with quick filters: plants/fungi "poisonous" and "edible", animals "dangerous" and "harmless"; per species the distribution on the map, articles from the library and a question to the AI. For questions like "Which poisonous plants are there in Italy?" the AI gets the species list as a source. | GBIF observations since 2000 for 239 countries, bundled as `assets/nature/range.bin` (`tools/nature/build_range.py`). Edibility and extra poisonous-mushroom warnings from Wikidata (CC0), strictly filtered, with a block list (`tools/nature/world/edible_world.py`) |
| **Emergency handbook** | 12 short, reviewed chapters (fire without a lighter, water, emergency signals, hypothermia, orientation, bivouac, first aid, ticks, thunderstorms, snakebite, poisoning). Always readable under "Knowledge", and the AI relies on it for these topics. | `assets/notfall/handbook_en.txt`, German `handbuch.txt` |
| **AI** | Local language model (Qwen 3.5, Gemma 4) running entirely on the phone. Can look up matching Wikipedia articles before answering and cites them as sources. | [llama.cpp](https://github.com/ggml-org/llama.cpp) (version `b12871`) via JNI |

> Rucksack is a tool for self-help. Its content – handbook, reference works, AI answers, species recognition and
> maps – may be incomplete, outdated or wrong. It does not replace medical advice, first-aid training or an expert
> identification of plants and mushrooms. Never eat anything based on the app alone.

## How the offline maps work

Protomaps builds a world map every day as a single PMTiles file (~140 GB). Using HTTP range requests, the app
reads only the directory and the tiles of the selected area and writes them into its own small PMTiles file
(`maps/pm/Extractor.kt`):

- The area (country outline from Natural Earth, ~3 km buffer) is drawn onto a tile grid; thanks to the Hilbert
  curve, each grid cell becomes one contiguous range of tile IDs.
- Only the affected leaf directories are loaded, identical tiles (sea, empty land) are stored only once, and
  neighbouring tiles are fetched in large requests (up to 8 MB) in parallel.
- Interrupted downloads resume; they are based on the same daily version of the world map.

A small server inside the app (`maps/MapTileServer.kt`, 127.0.0.1 only) serves the style, fonts, symbols and
tiles from all files to the map. Every detail level is its own source, so less detailed areas stay visible
when zooming in.

Detail levels: Overview (up to zoom 10), Detailed (up to zoom 14, recommended), Maximum (up to zoom 15, with every
building and all shops, about twice the size). Estimated sizes per country are in `assets/maps/sizes.json`
(computed with `SIZES=1 ./gradlew testReleaseUnitTest --tests '*SizeTableTest'`).

## How species recognition works

BioCLIP 2 is a CLIP model (ViT-L/14) trained on 214 million nature photos with species names. Photos and species
names end up in the same 768-dimensional space: the app only runs the photo through the model
(`nature/Encoder.kt`, ~0.3 s) and compares it with precomputed vectors of all species
(`assets/nature/species.emb`, int8). Frequently observed species get a small head start (`0.5 × ln(observations)`).

- Species list: all species with at least 5 research-grade observations in Europe on iNaturalist, plus worldwide
  all plants, fungi and invertebrates with at least 200 and all vertebrates with at least 100 research-grade
  observations, and a list of dangerous species (scripts in `tools/nature/world/`). English and German names come
  from there, warnings exist in both languages, synonyms are resolved via GBIF. The text vectors come from
  `txt_emb_species.npy` of TreeOfLife-200M; missing ones are computed in the same format with the text encoder of
  BioCLIP 2. Scripts in `tools/nature/`.
- The app downloads the model (307 MB) from one of three Hugging Face mirrors, pinned to a fixed revision and
  checked with SHA-256. All three were tested against the original model.
- Test with 70 iNaturalist photos from 2026 (taken after training): 89 % correct in first place, 96 % within the
  top five (`NATURE_MODEL=… NATURE_IMAGES=… ./gradlew testDebugUnitTest --tests '*NatureTest'`).

## How downloads work

The app downloads Wikipedia and models itself (`core/SegmentedDownload.kt`) instead of using Android's
DownloadManager: in 16 MB requests over 6–8 connections at once. For Kiwix files it reads the Metalink file
(`.meta4`) with all mirror servers and a SHA-1 checksum per 4 MB piece, briefly measures the speed of every server
and distributes the work accordingly (at most 4 connections per server). Every piece is verified before it is
saved; progress is saved continuously, so an interruption costs almost nothing. Test: 732 MB in 13 s (55 MB/s,
5 servers at once).

## Building

Requirements: JDK 17+, Android SDK (platform 36, build tools 36), NDK `28.2.13676358`, CMake `3.31.6`.

```bash
./scripts/fetch-llama.sh          # fetch llama.cpp into third_party/
./gradlew :app:assembleRelease    # or assembleDebug
```

Signing is optional and configured through environment variables (`RUCKSACK_KEYSTORE`,
`RUCKSACK_KEYSTORE_PASSWORD`, `RUCKSACK_KEY_ALIAS`, `RUCKSACK_KEY_PASSWORD`). The signing key itself is not part of
this repository. Without a key you get an unsigned release APK; `assembleDebug` is always installable.

On GitHub, `.github/workflows/build.yml` builds the APKs automatically, and `.github/workflows/places.yml`
prepares the emergency places once a month.

## Structure

```
app/src/main/cpp/            engine.cpp (llama.cpp chat with prefix cache), jni.cpp
app/src/main/java/app/rucksack/
  ai/       AiEngine (chat + Wikipedia sources), LlamaNative, Models (recommendations)
  nature/   NatureEngine (download, identification), Encoder (ONNX), SpeciesTable, Preprocess
  wiki/     WikiLibrary (ZIM files, search, sharing), ZimWeb (articles for the WebView), KiwixCatalog, TextTools
  maps/     MapLibrary, MapTileServer, pm/ (PMTiles reading and extraction)
  places/   emergency places (download, parsing, map layer data)
  search/   offline search (MVT reader, SQLite index)
  core/     Downloads, SegmentedDownload (several connections/servers), Metalink, Storage,
            Lang (language; texts are written as tr("Deutsch", "English") in the code, the other languages
            live in assets/i18n/<code>.json keyed by the English text, placeholders {0} {1} …), AppSettings
  ui/       Compose UI (home, knowledge, map, nature, AI), settings, GuideView (handbook), consent
tools/nature/                scripts for the species list and recognition tests (Python)
tools/places/                monthly emergency places per country (Python, osmium)
tools/i18n/                  translation tables
```

Storage on the phone: `Android/data/app.rucksack/files/zim` and `…/models`. You can also copy your own ZIM or
GGUF files there (e.g. via USB from a PC).

Important: when the app is uninstalled, Android deletes these folders too. Always install updates over the
existing app (same signing key) instead of uninstalling first.

## License

GPL-3.0 (because of libkiwix). Components: libkiwix/libzim (GPL-3.0), llama.cpp (MIT), MapLibre Native (BSD-2),
map data and emergency places © OpenStreetMap contributors (ODbL) via Protomaps and planet.openstreetmap.org /
Overpass API, map style @protomaps/basemaps (BSD-3), Noto Sans fonts (OFL), icons (MIT, tangrams/icons), country
borders Natural Earth (public domain), AndroidX / Jetpack Compose and Kotlin Coroutines (Apache-2.0), ONNX Runtime
(MIT), models Qwen 3.5 and Gemma 4 (Apache-2.0) and BioCLIP 2 (MIT, Imageomics Institute),
species distribution GBIF.org (CC BY / CC0 of the respective datasets), edibility data Wikidata (CC0), species
names from iNaturalist and GBIF.
