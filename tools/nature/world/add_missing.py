"""Gefährliche Arten ergänzen, die in den Listen fehlen (zu selten beobachtet oder Tiergruppe nicht abgefragt)."""
import json, urllib.request, urllib.parse, time
from danger_world import DANGER_WORLD
recs = json.load(open("world_records.json"))
have = {r["name"] for r in recs}
GROUP = {"Plantae": "Plantae", "Fungi": "Fungi", "Aves": "Aves", "Mammalia": "Mammalia", "Reptilia": "Reptilia",
         "Amphibia": "Amphibia", "Insecta": "Insecta", "Arachnida": "Arachnida", "Mollusca": "Mollusca",
         "Actinopterygii": "Actinopterygii"}
UA = {"User-Agent": "Rucksack-dev"}
def taxa(name, locale):
    q = {"q": name, "rank": "species", "locale": locale, "per_page": 5}
    d = json.load(urllib.request.urlopen(urllib.request.Request("https://api.inaturalist.org/v1/taxa?" + urllib.parse.urlencode(q), headers=UA), timeout=60))
    for t in d["results"]:
        if t["name"].lower() == name.lower(): return t
    return d["results"][0] if d["results"] else None
added = []
for name in DANGER_WORLD:
    if name in have: continue
    de = taxa(name, "de"); time.sleep(0.6)
    en = taxa(name, "en"); time.sleep(0.6)
    t = de or en
    if not t:
        print("nicht gefunden", name); continue
    iconic = t.get("iconic_taxon_name") or ""
    group = GROUP.get(iconic, "Marine" if iconic in ("Animalia", "Chromista", "Protozoa") or not iconic else iconic)
    if t["name"] != name: print("Name bei iNaturalist:", name, "->", t["name"])
    rec = dict(name=name, de=(de or {}).get("preferred_common_name") or "", en=(en or {}).get("preferred_common_name") or "",
               group=group, id=t["id"], count=max(t.get("observations_count") or 1, 1), src="danger")
    recs.append(rec); added.append(rec)
json.dump(recs, open("world_records.json", "w"), ensure_ascii=False)
print("ergänzt", len(added), [(r["name"], r["group"], r["de"], r["count"]) for r in added])
