import json, urllib.request, urllib.parse, random, os, time
recs = {r["name"] for r in json.load(open("world_records.json"))}
places = {"USA": 1, "Australia": 6744, "Brazil": 6878, "South Africa": 6986, "India": 6681, "Japan": 6737, "Mexico": 6793, "Kenya": 7042}
UA = {"User-Agent": "Rucksack-dev"}
random.seed(3)
meta = []
for pname, pid in places.items():
    q = {"quality_grade": "research", "place_id": pid, "d1": "2026-03-01", "photos": "true", "per_page": 200, "rank": "species", "order_by": "votes"}
    d = json.load(urllib.request.urlopen(urllib.request.Request("https://api.inaturalist.org/v1/observations?" + urllib.parse.urlencode(q), headers=UA), timeout=60))
    obs = [o for o in d["results"] if o.get("taxon") and o["taxon"]["name"] in recs and o.get("location")]
    random.shuffle(obs)
    seen = set(); n = 0
    for o in obs:
        t = o["taxon"]["name"]
        if t in seen: continue
        url = o["photos"][0]["url"].replace("square", "medium")
        fn = f"img/{t.replace(' ', '_')}_{o['id']}.jpg"
        try:
            urllib.request.urlretrieve(url, fn)
        except Exception as e:
            print("skip", e); continue
        lat, lon = map(float, o["location"].split(","))
        meta.append({"file": fn, "truth": t, "obs": o["id"], "lat": lat, "lon": lon, "place": pname})
        seen.add(t); n += 1
        if n >= 6: break
    print(pname, n, flush=True)
    time.sleep(1)
json.dump(meta, open("img/meta.json", "w"), indent=0)
print(len(meta))
