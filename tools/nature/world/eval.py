import json, numpy as np, collections, sys, os
meta = json.load(open("test_meta.json")); F = np.load("test_feats.npz")["f"]
R = json.load(open("/home/claude/rucksack/app/src/main/assets/maps/regions.json"))
def contains(P, lon, lat):
    inside = False
    for p in P:
        n = len(p) // 2; j = n - 1
        for i in range(n):
            xi, yi, xj, yj = p[2*i], p[2*i+1], p[2*j], p[2*j+1]
            if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / (yj - yi) + xi: inside = not inside
            j = i
    return inside
def region_at(lat, lon):
    for r in R:
        P = r["polygons"]; xs = [x for p in P for x in p[0::2]]; ys = [y for p in P for y in p[1::2]]
        if min(xs) <= lon <= max(xs) and min(ys) <= lat <= max(ys) and contains(P, lon, lat): return r
    return None
for m in meta:
    r = region_at(m["lat"], m["lon"]) if "lat" in m else None
    m["region"] = r["id"] if r else None; m["cont"] = r["continent"] if r else None
print("ohne Land:", [m["file"] for m in meta if not m["region"]])

z = np.load("world_emb.npz", allow_pickle=True); names = [str(x) for x in z["names"]]; emb = z["emb"]
keep = json.load(open("world_keep.json"))
scale = np.abs(emb).max(1) / 127; q = np.clip(np.round(emb / scale[:, None]), -127, 127); embq = (q * scale[:, None]).astype(np.float32)
prior = np.log(np.array([max(r["count"], 1) for r in keep], np.float32))
keys = json.load(open("gbif_world.json"))
key_to = collections.defaultdict(list)
for i, n in enumerate(names):
    k = keys.get(n, [None])[0]
    if k: key_to[int(k)].append(i)
pres = {}
for r in R:
    f = f"/home/claude/dist/facets/{r.get('iso','')}.json"
    s = set()
    if os.path.exists(f):
        for key, cnt in json.load(open(f)):
            s.update(key_to.get(key, ()))
    pres[r["id"]] = s
cont_of = {r["id"]: r["continent"] for r in R}
def bonus(region, cb, kb):
    b = np.zeros(len(names), np.float32)
    if not region: return b
    for rid, s in pres.items():
        if cont_of[rid] == cont_of[region] and rid != region and s: b[list(s)] = np.maximum(b[list(s)], kb)
    if pres[region]: b[list(pres[region])] = cb
    return b
idx = {n: i for i, n in enumerate(names)}
print("truth missing:", [m["truth"] for m in meta if m["truth"] not in idx])
cache = {}
for cb, kb, pw in [(0, 0, 0.5), (3, 1.5, 0.5)]:
    res = collections.Counter()
    for m, f in zip(meta, F):
        key = (m["region"], cb, kb)
        if key not in cache: cache[key] = bonus(m["region"], cb, kb)
        logits = 100 * (embq @ f) + pw * prior + cache[key]
        top = np.argsort(-logits)[:5]
        preds = [names[i] for i in top]
        res[m["set"] + "_n"] += 1
        res[m["set"] + "_1"] += preds[0] == m["truth"]; res[m["set"] + "_5"] += m["truth"] in preds
    print(f"country {cb} continent {kb} prior {pw}: EU top1 {res['eu_1']}/{res['eu_n']} top5 {res['eu_5']} | world top1 {res['world_1']}/{res['world_n']} top5 {res['world_5']}", flush=True)
