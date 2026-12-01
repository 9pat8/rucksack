"""Europa-Liste + weltweite Liste zusammenführen -> world_records.json"""
import json
VERT = {"Aves", "Mammalia", "Reptilia", "Amphibia"}
def thr(g): return 100 if g in VERT else 200
def binom(n):
    p = n.split(); return p[0] + " " + p[1] if len(p) >= 2 else None
recs = {}
def add(t, source):
    if t["rank"] not in ("species", "subspecies", "variety", "form"): return
    b = binom(t["name"])
    if not b: return
    k = b.lower()
    r = recs.get(k)
    if r is None:
        recs[k] = dict(name=b, de=t["de"], en=t["en"], group=t["group"], id=t["id"], count=t["count"], src=source)
    else:
        if t["rank"] == "species":
            r["de"] = t["de"] or r["de"]; r["en"] = t["en"] or r["en"]; r["id"] = t["id"]
        r["count"] = max(r["count"], t["count"]) if source != r["src"] else r["count"] + t["count"]
eu = json.load(open("/home/claude/nature/inat_europe.json"))
for t in eu: add(t, "eu")
world = []
for k in "pio": world += json.load(open(f"inat_world_{k}.json"))
for t in world:
    if t["count"] >= thr(t["group"]) or t["name"].lower() in recs: add(t, "world")
# Gefährliche Arten immer aufnehmen, wenn sie in der Weltliste stehen
from danger_world import DANGER_WORLD
for t in world:
    if binom(t["name"]) in DANGER_WORLD: add(t, "world")
out = sorted(recs.values(), key=lambda r: -r["count"])
json.dump(out, open("world_records.json", "w"), ensure_ascii=False)
import collections
print(len(out), collections.Counter(r["group"] for r in out))
