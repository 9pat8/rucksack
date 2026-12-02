"""Notfall-Orte pro Land aus OpenStreetMap vorbereiten (für die App, als GitHub-Release).

Liest die Länderdateien von Geofabrik (OSM-Daten, ODbL), filtert die Orte, die die App zeigt
(Spitäler, Arztpraxen, Apotheken, Drogerien, Defibrillatoren, Rettung/Feuerwehr/Polizei, Schutzräume,
Bunker, Notfalltreffpunkte) und schreibt pro Land eine Datei <ISO>.json.gz im selben Format wie die
Overpass-API («out center tags»). Die App liest sie mit demselben Code wie die Overpass-Antwort.

So bleibt die Last für alle Nutzer bei einem monatlichen Durchlauf statt bei jedem Handy.

Aufrufe:
  python3 build_places.py --part europe --regions …/regions.json --out out     # alle Länder eines Kontinents (Geofabrik)
  python3 build_places.py --input li.osm.pbf --iso LI --regions …/regions.json --out out   # eine Datei (Test)
"""
import argparse, gzip, json, os, shutil, subprocess, sys, time, urllib.request

import osmium

UA = "Rucksack-places-build/1 (monthly, GitHub Actions)"
INDEX = "https://download.geofabrik.de/index-v1-nogeom.json"

PAIRS = [
    ("amenity", "hospital"), ("amenity", "pharmacy"), ("amenity", "doctors"), ("amenity", "clinic"),
    ("amenity", "fire_station"), ("amenity", "police"),
    ("healthcare", "hospital"), ("healthcare", "doctor"), ("healthcare", "clinic"), ("healthcare", "centre"),
    ("shop", "chemist"),
    ("emergency", "disaster_help_point"), ("emergency", "defibrillator"), ("emergency", "ambulance_station"),
    ("shelter_type", "bomb_shelter"),
    ("bunker_type", "bomb_shelter"), ("bunker_type", "air_raid_shelter"), ("bunker_type", "nuclear"),
    ("military", "bunker"), ("building", "bunker"),
]
KEEP = {"name", "short_name", "amenity", "healthcare", "shop", "emergency", "shelter_type", "bunker_type", "military",
        "building", "phone", "opening_hours", "operator", "description", "defibrillator:location", "indoor", "access",
        "disused", "abandoned", "historic", "historic:military"}
LANGS = ["de", "en", "fr", "it", "es", "pt", "ru", "zh", "ar", "hi", "bn"]
KEEP_PREFIX = tuple(["addr:", "contact:"] + ["name:" + l for l in LANGS] + ["defibrillator:location:" + l for l in LANGS])


def keep_tags(tags):
    out = {}
    for t in tags:
        k = t.k
        if k in KEEP or k.startswith(KEEP_PREFIX):
            out[k] = t.v
    return out


def prefilter(path, tmp):
    """Grosse Dateien zuerst mit osmium-tool verkleinern (viel schneller, wenig Speicher)."""
    if not shutil.which("osmium"):
        return path
    groups = {}
    for k, v in PAIRS:
        groups.setdefault(k, []).append(v)
    expr = ["nwr/%s=%s" % (k, ",".join(vs)) for k, vs in groups.items()]
    out = os.path.join(tmp, "filtered.osm.pbf")
    subprocess.run(["osmium", "tags-filter", "--overwrite", "-o", out, path] + expr, check=True)
    return out


def extract(path):
    """Gefilterte Orte einer OSM-Datei als Overpass-artige Elemente."""
    flt = osmium.filter.TagFilter(*PAIRS)
    fp = osmium.FileProcessor(path).with_areas(flt).with_filter(flt)
    out = []
    for o in fp:
        if o.is_node():
            if not o.location.valid():
                continue
            out.append({"type": "node", "id": o.id, "lat": round(o.location.lat, 6), "lon": round(o.location.lon, 6),
                        "tags": keep_tags(o.tags)})
        elif o.is_way():
            pts = [(n.location.lat, n.location.lon) for n in o.nodes if n.location.valid()]
            if not pts:
                continue
            lat = sum(p[0] for p in pts) / len(pts)
            lon = sum(p[1] for p in pts) / len(pts)
            out.append({"type": "way", "id": o.id, "center": {"lat": round(lat, 6), "lon": round(lon, 6)},
                        "tags": keep_tags(o.tags)})
        elif o.is_area() and not o.from_way():
            # Multipolygon-Relation: Mitte des grössten Aussenrings
            best = []
            for ring in o.outer_rings():
                pts = [(n.lat, n.lon) for n in ring if n.location.valid()]
                if len(pts) > len(best):
                    best = pts
            if not best:
                continue
            lat = sum(p[0] for p in best) / len(best)
            lon = sum(p[1] for p in best) / len(best)
            out.append({"type": "relation", "id": o.orig_id(), "center": {"lat": round(lat, 6), "lon": round(lon, 6)},
                        "tags": keep_tags(o.tags)})
    return out


# ------------------------------------------------------------- Länderumrisse (aus der App)

class Countries:
    def __init__(self, path):
        self.by_iso = {}
        for r in json.load(open(path, encoding="utf-8")):
            if r.get("iso") and len(r["iso"]) == 2:
                self.by_iso[r["iso"]] = r["polygons"]

    @staticmethod
    def _inside(polys, lon, lat):
        inside = False
        for p in polys:
            n = len(p) // 2
            j = n - 1
            for i in range(n):
                xi, yi, xj, yj = p[2 * i], p[2 * i + 1], p[2 * j], p[2 * j + 1]
                if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / (yj - yi) + xi:
                    inside = not inside
                j = i
        return inside

    def contains(self, iso, lat, lon, margin=0.03):
        polys = self.by_iso.get(iso)
        if not polys:
            return False
        if self._inside(polys, lon, lat):
            return True
        if not margin:
            return False
        return any(self._inside(polys, lon + dx, lat + dy) for dx, dy in
                   [(-margin, 0), (margin, 0), (0, -margin), (0, margin), (-margin, -margin), (margin, margin), (-margin, margin), (margin, -margin)])


def assign(elements, isos, countries):
    """Orte den Ländern zuordnen. Bei Dateien mit einem Land gehört alles dazu."""
    if len(isos) == 1:
        return {isos[0]: elements}
    out = {i: [] for i in isos}
    for e in elements:
        lat = e["lat"] if "lat" in e else e["center"]["lat"]
        lon = e["lon"] if "lon" in e else e["center"]["lon"]
        # erst genau im (vereinfachten) Umriss, sonst mit etwas Rand an der Grenze
        hit = next((i for i in isos if countries.contains(i, lat, lon, margin=0)), None) or \
            next((i for i in isos if countries.contains(i, lat, lon)), None)
        if hit:
            out[hit].append(e)
    return out


def write(out_dir, iso, elements, stamp):
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, iso + ".json.gz")
    # bereits vorhandene (aus einer anderen Datei desselben Landes) zusammenführen
    if os.path.exists(path):
        with gzip.open(path, "rt", encoding="utf-8") as f:
            old = json.load(f)["elements"]
        seen = {(e["type"], e["id"]) for e in elements}
        elements = elements + [e for e in old if (e["type"], e["id"]) not in seen]
    doc = {"version": 0.6, "generator": "Rucksack places build (Geofabrik/OSM)",
           "osm3s": {"timestamp_osm_base": stamp, "copyright": "© OpenStreetMap contributors, ODbL"},
           "elements": elements}
    with gzip.open(path, "wt", encoding="utf-8", compresslevel=9) as f:
        json.dump(doc, f, ensure_ascii=False, separators=(",", ":"))
    return path


# ------------------------------------------------------------- Geofabrik

def get(url, path=None):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=300) as r:
                if path is None:
                    return r.read()
                with open(path, "wb") as f:
                    while True:
                        b = r.read(1 << 20)
                        if not b:
                            break
                        f.write(b)
                return path
        except Exception as e:
            print("  Fehler", url, e, file=sys.stderr)
            time.sleep(30 * (attempt + 1))
    raise SystemExit("nicht erreichbar: " + url)


def plan(part):
    """Länderdateien eines Kontinents: pro ISO-Code möglichst eine eigene Datei, sonst eine gemeinsame."""
    feats = [f["properties"] for f in json.loads(get(INDEX))["features"]]
    by_id = {f["id"]: f for f in feats}

    def top(f):
        while f.get("parent") in by_id:
            f = by_id[f["parent"]]
        return f["id"]

    cands = [f for f in feats if f.get("iso3166-1:alpha2") and top(f) == part and f.get("urls", {}).get("pbf")]

    def depth(f):
        d = 0
        while f.get("parent") in by_id:
            f = by_id[f["parent"]]
            d += 1
        return d

    single = {}
    for f in sorted(cands, key=depth):
        isos = f["iso3166-1:alpha2"]
        if len(isos) == 1 and isos[0] not in single:
            single[isos[0]] = f
    jobs = [(f["urls"]["pbf"], [iso]) for iso, f in single.items()]
    for f in cands:
        rest = [i for i in f["iso3166-1:alpha2"] if i not in single]
        if len(f["iso3166-1:alpha2"]) > 1 and rest:
            jobs.append((f["urls"]["pbf"], rest))
    return jobs


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--part", help="Geofabrik-Kontinent, z.B. europe")
    ap.add_argument("--input", help="eine OSM-Datei (.osm.pbf oder .osm)")
    ap.add_argument("--iso", help="ISO-Codes zu --input, z.B. LI oder IL,PS")
    ap.add_argument("--regions", required=True)
    ap.add_argument("--out", default="out")
    ap.add_argument("--tmp", default="tmp")
    a = ap.parse_args()
    countries = Countries(a.regions)
    stamp = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    if a.input:
        jobs = [(a.input, a.iso.split(","))]
    else:
        jobs = plan(a.part)
        print(len(jobs), "Dateien für", a.part)
    os.makedirs(a.tmp, exist_ok=True)
    for src, isos in jobs:
        t0 = time.time()
        path = src
        if src.startswith("http"):
            path = os.path.join(a.tmp, "in.osm.pbf")
            get(src, path)
        elements = extract(prefilter(path, a.tmp))
        for iso, els in assign(elements, isos, countries).items():
            if els:
                write(a.out, iso, els, stamp)
            print(f"{iso}: {len(els)} Orte ({src.rsplit('/', 1)[-1]}, {time.time() - t0:.0f} s)", flush=True)
        for f in ("in.osm.pbf", "filtered.osm.pbf"):
            if os.path.exists(os.path.join(a.tmp, f)):
                os.remove(os.path.join(a.tmp, f))


if __name__ == "__main__":
    main()
