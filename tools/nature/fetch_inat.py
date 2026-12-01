"""Collect European species with research-grade iNaturalist observations, with German names.

Output: inat_europe.json  -> list of {id, name, rank, de, en, group, count}
"""
import json, sys, time, urllib.request, urllib.parse

GROUPS = ["Plantae", "Fungi", "Aves", "Mammalia", "Reptilia", "Amphibia",
          "Insecta", "Arachnida", "Mollusca", "Actinopterygii"]
MIN_COUNT = int(sys.argv[1]) if len(sys.argv) > 1 else 10
UA = "Rucksack-dev/0.4 (offline field guide; contact via github)"


def get(params):
    url = "https://api.inaturalist.org/v1/observations/species_counts?" + urllib.parse.urlencode(params)
    for attempt in range(6):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except Exception as e:  # noqa
            print("retry", attempt, e, file=sys.stderr)
            time.sleep(5 * (attempt + 1))
    raise RuntimeError(url)


out = []
for g in GROUPS:
    page = 1
    while True:
        d = get({"place_id": 97391, "quality_grade": "research", "iconic_taxa": g,
                 "per_page": 500, "page": page, "locale": "de"})
        res = d["results"]
        stop = not res
        for r in res:
            if r["count"] < MIN_COUNT:
                stop = True
                break
            t = r["taxon"]
            out.append({"id": t["id"], "name": t["name"], "rank": t["rank"],
                        "de": t.get("preferred_common_name") or "",
                        "en": t.get("english_common_name") or "",
                        "group": g, "count": r["count"]})
        print(g, page, len(out), res[-1]["count"] if res else None, file=sys.stderr)
        if stop or len(res) < 500:
            break
        page += 1
        time.sleep(1.2)
    time.sleep(1.2)

json.dump(out, open("inat_europe.json", "w"), ensure_ascii=False)
print("total", len(out))
