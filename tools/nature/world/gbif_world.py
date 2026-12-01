"""GBIF-Schlüssel und Taxonomie für alle Arten der Weltliste -> gbif_world.json {name: [key, matchType, [kingdom, phylum, class, order, family, genus, species]]}"""
import json, time, urllib.parse, urllib.request, concurrent.futures as cf, os
recs = json.load(open("world_records.json"))
OUT = "gbif_world.json"
done = json.load(open(OUT)) if os.path.exists(OUT) else {}
KINGDOM = {"Plantae": "Plantae", "Fungi": "Fungi"}
def match(r):
    q = {"name": r["name"], "strict": "true", "kingdom": KINGDOM.get(r["group"], "Animalia")}
    for attempt in range(5):
        try:
            with urllib.request.urlopen("https://api.gbif.org/v1/species/match?" + urllib.parse.urlencode(q), timeout=30) as f:
                d = json.load(f)
            tax = [d.get(k) or "" for k in ("kingdom", "phylum", "class", "order", "family", "genus")] + [(d.get("species") or "").split(" ")[-1] if d.get("species") else ""]
            return r["name"], [d.get("speciesKey") or d.get("acceptedUsageKey") or d.get("usageKey"), d.get("matchType"), tax]
        except Exception:
            time.sleep(2 + attempt * 4)
    return r["name"], [None, "ERROR", []]
todo = [r for r in recs if r["name"] not in done]
print(len(recs), "todo", len(todo), flush=True)
t0 = time.time()
with cf.ThreadPoolExecutor(40) as ex:
    for i, (name, v) in enumerate(ex.map(match, todo)):
        done[name] = v
        if i % 5000 == 0:
            json.dump(done, open(OUT, "w")); print(i, round(time.time() - t0), flush=True)
json.dump(done, open(OUT, "w"))
import collections
print(collections.Counter(v[1] for v in done.values()), flush=True)
