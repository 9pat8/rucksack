# Preparing emergency places (free, for any number of users)

Without this, every phone queries the public Overpass servers directly. They are often overloaded, and with many
users the load would keep growing. That is why there is a second route:

1. **Once a month** GitHub Actions (`.github/workflows/places.yml`) reads the OpenStreetMap planet file from
   [planet.openstreetmap.org](https://planet.openstreetmap.org/) (hosted on Amazon S3 without bandwidth limits).
   The file (~85 GB) does not fit on the GitHub runner, so it is streamed and filtered with `osmium` in up to three
   passes. `build_places.py` assigns the places to countries using the borders in `regions.json` and puts one small
   file per country, `<ISO>.json.gz` (e.g. `CH.json.gz`), into the GitHub release `places`.
   (Geofabrik blocks cloud servers, so the country extracts from there cannot be used.)
2. **The app** first downloads this single file when you tap "Load emergency places" (usually under 1 MB, one
   request, seconds instead of minutes). Only if it does not exist or cannot be reached does it query the Overpass
   servers as before.

Cost: none. GitHub Actions and release downloads are free for public repositories (fair use). The load is one run
per month, no matter how many people use the app.

## Setup

1. Public GitHub repository with this source code.
2. Start the "places" workflow once by hand under *Actions* (*Run workflow*). A run takes about two to three hours.
   After that it runs by itself every month.
3. Set the address for the app in `gradle.properties`:

   ```
   placesUrl=https://github.com/<USER>/<REPO>/releases/download/places
   ```

   and rebuild the app. Without this line the app only uses Overpass.

## Testing locally

```
pip install osmium shapely numpy
sudo apt install osmium-tool
python3 build_places.py --input liechtenstein.osm.pbf --iso LI \
    --regions ../../app/src/main/assets/maps/regions.json --out out
```

Without `--iso`, the places are assigned to all countries. `--planet FILE` tests the planet route with any
complete `.osm.pbf`. The result has the same format as an Overpass answer (`out center tags`), and the app reads it
with the same code.

Data: © OpenStreetMap contributors, ODbL.
