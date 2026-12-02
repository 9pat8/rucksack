"""Notfall-Orte pro Land aus OpenStreetMap vorbereiten (für die App, als GitHub-Release).

Liest die OpenStreetMap-Weltdatei (ODbL, gestreamt) oder eine kleine OSM-Datei, filtert die Orte, die die App zeigt
(Spitäler, Arztpraxen, Apotheken, Drogerien, Defibrillatoren, Rettung/Feuerwehr/Polizei, Schutzräume,
Bunker, Notfalltreffpunkte) und schreibt pro Land eine Datei <ISO>.json.gz im selben Format wie die
Overpass-API («out center tags»). Die App liest sie mit demselben Code wie die Overpass-Antwort.

So bleibt die Last für alle Nutzer bei einem monatlichen Durchlauf statt bei jedem Handy.

Aufrufe:
  python3 build_places.py --planet --regions …/regions.json --out out     # ganze Welt (planet.openstreetmap.org)
  python3 build_places.py --input li.osm.pbf --iso LI --regions …/regions.json --out out   # eine Datei (Test)
"""
import argparse, gzip, json, os, re, shutil, subprocess, sys, time

import osmium

UA = "Rucksack-places-build/2 (monthly, GitHub Actions; github.com/9pat8/rucksack)"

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
    doc = {"version": 0.6, "generator": "Rucksack places build (OpenStreetMap planet)",
           "osm3s": {"timestamp_osm_base": stamp, "copyright": "© OpenStreetMap contributors, ODbL"},
           "elements": elements}
    with gzip.open(path, "wt", encoding="utf-8", compresslevel=9) as f:
        json.dump(doc, f, ensure_ascii=False, separators=(",", ":"))
    return path


# ------------------------------------------------------------- Weltdatei (planet.openstreetmap.org)
#
# Geofabrik sperrt Cloud-Server (auch GitHub Actions). Die offizielle Weltdatei liegt bei Amazon S3 ohne
# Mengengrenze. Sie ist zu gross für die Festplatte (~85 GB), darum wird sie gestreamt, in bis zu drei
# Durchgängen: 1) passende Orte, 2) Punkte ihrer Wege und die Wege von Multipolygonen, 3) deren Punkte.

PLANET = "https://planet.openstreetmap.org/pbf/planet-latest.osm.pbf"


def resolve(url):
    """Die «latest»-Adresse auf die datierte Datei auflösen, damit alle Durchgänge dieselbe lesen."""
    if not url.startswith("http"):
        return url
    out = subprocess.run(["curl", "-sSIL", "-o", "/dev/null", "-w", "%{url_effective}", "-A", UA, url],
                         capture_output=True, text=True, check=True).stdout.strip()
    return out or url


def stream(url, cmd):
    """osmium-Befehl mit der (gestreamten) Weltdatei als Eingabe ausführen; bei Abbruch bis zu 2x neu."""
    for attempt in range(3):
        t0 = time.time()
        if url.startswith("http"):
            src = subprocess.Popen(["curl", "-sSfL", "--retry", "5", "-A", UA, url], stdout=subprocess.PIPE)
            r = subprocess.run(cmd, stdin=src.stdout)
            src.stdout.close()
            ok = src.wait() == 0 and r.returncode == 0
        else:
            with open(url, "rb") as f:
                ok = subprocess.run(cmd, stdin=f).returncode == 0
        print("  %s: %s (%.0f min)" % (cmd[1], "ok" if ok else "Fehler", (time.time() - t0) / 60), flush=True)
        if ok:
            return
        time.sleep(60)
    raise SystemExit("Weltdatei konnte nicht gelesen werden")


class Refs(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.nodes, self.ways, self.rel_ways = set(), set(), set()

    def way(self, w):
        self.ways.add(w.id)
        for n in w.nodes:
            self.nodes.add(n.ref)

    def relation(self, r):
        for m in r.members:
            if m.type == "w":
                self.rel_ways.add(m.ref)


def write_ids(path, nodes=(), ways=()):
    with open(path, "w") as f:
        for i in sorted(nodes):
            f.write("n%d\n" % i)
        for i in sorted(ways):
            f.write("w%d\n" % i)
    return len(nodes) + len(ways)


def from_planet(url, tmp):
    """Alle gesuchten Orte der Welt samt den nötigen Punkten als kleine Datei."""
    groups = {}
    for k, v in PAIRS:
        groups.setdefault(k, []).append(v)
    expr = ["nwr/%s=%s" % (k, ",".join(vs)) for k, vs in groups.items()]
    p1, p2, p3, ids = (os.path.join(tmp, n) for n in ("p1.osm.pbf", "p2.osm.pbf", "p3.osm.pbf", "ids.txt"))
    files = [p1]
    print("Durchgang 1: Orte", flush=True)
    stream(url, ["osmium", "tags-filter", "-F", "pbf", "-R", "--overwrite", "-o", p1, "-"] + expr)
    r1 = Refs()
    r1.apply_file(p1)
    need_ways = r1.rel_ways - r1.ways
    print("  %d Wege, %d Punkte für Wege, %d Wege für Flächen" % (len(r1.ways), len(r1.nodes), len(need_ways)), flush=True)
    print("Durchgang 2: Punkte und Wege", flush=True)
    write_ids(ids, r1.nodes, need_ways)
    stream(url, ["osmium", "getid", "-F", "pbf", "--overwrite", "-i", ids, "-o", p2, "-"])
    files.append(p2)
    if need_ways:
        r2 = Refs()
        r2.apply_file(p2)
        missing = r2.nodes - r1.nodes
        if missing:
            print("Durchgang 3: %d Punkte der Flächen" % len(missing), flush=True)
            write_ids(ids, missing)
            stream(url, ["osmium", "getid", "-F", "pbf", "--overwrite", "-i", ids, "-o", p3, "-"])
            files.append(p3)
    merged = os.path.join(tmp, "all.osm.pbf")
    subprocess.run(["osmium", "merge", "--overwrite", "-o", merged] + files, check=True)
    return merged


def assign_all(elements, countries):
    """Orte allen Ländern zuordnen (schnell, mit shapely): im Umriss, sonst nächstes Land bis ~5 km."""
    import numpy as np
    import shapely
    lat = np.array([e["lat"] if "lat" in e else e["center"]["lat"] for e in elements])
    lon = np.array([e["lon"] if "lon" in e else e["center"]["lon"] for e in elements])
    pts = shapely.points(lon, lat)
    tree = shapely.STRtree(pts)
    isos = [i for i in countries.by_iso]
    rings, owner = [], []
    for ci, iso in enumerate(isos):
        for p in countries.by_iso[iso]:
            if len(p) >= 6:
                rings.append(shapely.Polygon(list(zip(p[0::2], p[1::2]))))
                owner.append(ci)
    # Umrisse mit Löchern sind als zusätzliche Ringe gespeichert: drinnen = ungerade Anzahl Treffer
    country = np.full(len(elements), -1)
    pi, pc = [], []
    for ring, ci in zip(rings, owner):
        idx = tree.query(ring, predicate="contains")
        pi.append(idx)
        pc.append(np.full(len(idx), ci))
    if pi:
        key = np.concatenate(pi).astype(np.int64) * 1000 + np.concatenate(pc)
        k, n = np.unique(key, return_counts=True)
        k = k[n % 2 == 1]
        country[k // 1000] = k % 1000
    rest = np.where(country < 0)[0]
    if len(rest):
        rtree = shapely.STRtree(rings)
        ri, near = rtree.query_nearest(pts[rest], max_distance=0.05, return_distance=False)
        country[rest[ri]] = np.array(owner)[near]
    out = {}
    for e, c in zip(elements, country):
        if c >= 0:
            out.setdefault(isos[c], []).append(e)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--planet", nargs="?", const=PLANET, help="Weltdatei (Adresse oder Datei), Standard: planet.openstreetmap.org")
    ap.add_argument("--input", help="eine kleine OSM-Datei (.osm.pbf oder .osm), z.B. zum Testen")
    ap.add_argument("--iso", help="nur mit --input: ISO-Codes, z.B. LI oder IL,PS (sonst alle Länder)")
    ap.add_argument("--regions", required=True)
    ap.add_argument("--out", default="out")
    ap.add_argument("--tmp", default="tmp")
    a = ap.parse_args()
    countries = Countries(a.regions)
    stamp = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    os.makedirs(a.tmp, exist_ok=True)
    t0 = time.time()
    if a.planet:
        url = resolve(a.planet)
        print("Weltdatei:", url, flush=True)
        m = re.search(r"planet-(\d\d)(\d\d)(\d\d)", url)
        if m:
            stamp = "20%s-%s-%sT00:00:00Z" % m.groups()
        path = from_planet(url, a.tmp)
    else:
        path = prefilter(a.input, a.tmp)
    elements = extract(path)
    print(len(elements), "Orte gefunden", flush=True)
    if a.iso:
        groups = assign(elements, a.iso.split(","), countries)
    else:
        groups = assign_all(elements, countries)
    for iso, els in sorted(groups.items()):
        if len(iso) == 2 and els:
            write(a.out, iso, els, stamp)
    print("%d Länder, %d Orte zugeordnet (%.0f min)" % (sum(1 for v in groups.values() if v), sum(len(v) for v in groups.values()), (time.time() - t0) / 60), flush=True)


if __name__ == "__main__":
    main()
