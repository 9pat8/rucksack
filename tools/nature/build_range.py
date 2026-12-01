"""Verbreitung der Arten: pro Land die nachgewiesenen Arten (GBIF, Beobachtungen seit 2000) -> assets/nature/range.bin
Format: "RKRG" u16 version=2 u16 Länder; je Land: u8 Länge + Region-ID (ASCII), u32 Anzahl, Anzahl x u24 Artindex (häufigste zuerst)."""
import json, struct, time, urllib.request, urllib.parse, concurrent.futures as cf, collections, os
ROOT = os.environ.get("ASSETS", os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/assets"))
regions = json.load(open(f"{ROOT}/maps/regions.json"))
rows = [l.rstrip("\n").split("\t") for l in open(f"{ROOT}/nature/species.tsv", encoding="utf-8")]
keys = json.load(open(os.environ.get("GBIF_KEYS", "gbif_world.json")))
key_to_idx = collections.defaultdict(list)   # mehrere Namen können zur gleichen GBIF-Art gehören
for i, r in enumerate(rows):
    k = keys.get(r[0], [None])[0]
    if k: key_to_idx[int(k)].append(i)
print("species with key:", len(key_to_idx), "of", len(rows))
CACHE = os.environ.get("FACETS", "facets"); os.makedirs(CACHE, exist_ok=True)
def facet(iso):
    path = f"{CACHE}/{iso}.json"
    if os.path.exists(path): return json.load(open(path))
    out = []; offset = 0
    while True:
        q = {"country": iso, "basisOfRecord": "HUMAN_OBSERVATION", "occurrenceStatus": "PRESENT", "year": "2000,2026",
             "facet": "speciesKey", "facetLimit": 100000, "facetOffset": offset, "facetMincount": 3, "limit": 0}
        for attempt in range(5):
            try:
                with urllib.request.urlopen("https://api.gbif.org/v1/occurrence/search?" + urllib.parse.urlencode(q), timeout=120) as f:
                    d = json.load(f)
                break
            except Exception as e:
                time.sleep(5 + attempt * 10)
        else:
            raise RuntimeError(iso)
        counts = d["facets"][0]["counts"] if d.get("facets") else []
        out += [[int(c["name"]), c["count"]] for c in counts]
        if len(counts) < 100000: break
        offset += 100000
    json.dump(out, open(path, "w"))
    return out
todo = [r for r in regions if len(r.get("iso", "")) == 2 and r["iso"].isalpha()]
print("countries:", len(todo), "skipped:", [r["id"] for r in regions if r not in todo])
res = {}
with cf.ThreadPoolExecutor(6) as ex:
    for r, data in zip(todo, ex.map(lambda r: facet(r["iso"]), todo)):
        res[r["id"]] = data
buf = bytearray(b"RKRG") + struct.pack("<HH", 2, len(todo))
total = 0; per = {}
for r in todo:
    seen = set(); idxs = []
    for key, cnt in sorted(res[r["id"]], key=lambda x: -x[1]):
        for i in key_to_idx.get(key, ()):
            if i not in seen:
                seen.add(i); idxs.append(i)
    rid = r["id"].encode()
    buf += struct.pack("<B", len(rid)) + rid + struct.pack("<I", len(idxs)) + b"".join(struct.pack("<HB", i & 0xFFFF, i >> 16) for i in idxs)
    total += len(idxs); per[r["id"]] = len(idxs)
open(f"{ROOT}/nature/range.bin", "wb").write(buf)
print("entries", total, "bytes", len(buf))
print("CHE", per.get("CHE"), "DEU", per.get("DEU"), "USA", per.get("USA"), "AUS", per.get("AUS"))
species_countries = collections.Counter()
for r in todo:
    pass
