"""Resolve unmatched iNaturalist names via the GBIF backbone -> gbif_match.json"""
import json, urllib.request, urllib.parse, concurrent.futures as cf, time

UA = {"User-Agent": "Rucksack-dev/0.4 (offline field guide)"}
KINGDOM = {"Plantae": "Plantae", "Fungi": "Fungi"}


def match(rec):
    q = {"name": rec["name"], "strict": "false"}
    q["kingdom"] = KINGDOM.get(rec["group"], "Animalia")
    url = "https://api.gbif.org/v1/species/match?" + urllib.parse.urlencode(q)
    for a in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30) as r:
                d = json.load(r)
            return rec["name"], {k: d.get(k) for k in ("kingdom", "phylum", "class", "order", "family", "genus",
                                                       "species", "status", "matchType", "confidence", "rank")}
        except Exception:
            time.sleep(2 * (a + 1))
    return rec["name"], None


um = json.load(open("unmatched.json"))
res = {}
with cf.ThreadPoolExecutor(6) as ex:
    for i, (n, d) in enumerate(ex.map(match, um)):
        res[n] = d
        if i % 500 == 0:
            print(i)
json.dump(res, open("gbif_match.json", "w"), ensure_ascii=False)
print("done", len(res))
