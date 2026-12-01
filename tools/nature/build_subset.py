"""Match the iNaturalist Europe list with TreeOfLife embeddings -> subset.npz"""
import json, collections
import numpy as np

tol = json.load(open("txt_emb_species.json"))
raw = np.load("txt_emb_species.npy", mmap_mode="r")  # (768, N)

by_bin = collections.defaultdict(list)
for i, (tax, common) in enumerate(tol):
    g, s = tax[5], tax[6]
    if not g or not s:
        continue
    ep = s.split()[0]
    by_bin[(g + " " + ep).lower()].append(i)

inat = json.load(open("inat_europe.json"))
seen = {}
unmatched = []
for t in inat:
    if t["rank"] not in ("species", "subspecies", "variety", "form"):
        continue
    parts = t["name"].split()
    if len(parts) < 2:
        continue
    b = (parts[0] + " " + parts[1]).lower()
    if b in seen:
        seen[b]["count"] += t["count"]
        if t["rank"] == "species":
            seen[b].update(de=t["de"] or seen[b]["de"], en=t["en"] or seen[b]["en"], id=t["id"])
        continue
    rec = dict(t)
    rec["name"] = parts[0] + " " + parts[1]
    seen[b] = rec

finite = lambda c: bool(np.isfinite(raw[:, c]).all()) and float(np.linalg.norm(raw[:, c])) > 0.5
gb = json.load(open("gbif_match.json"))
recs, cols, compute = [], [], []
for b, rec in seen.items():
    idx = by_bin.get(b)
    if not idx:
        g = gb.get(rec["name"]) or {}
        if g.get("species"):
            gs = g["species"].split()
            idx = by_bin.get((gs[0] + " " + gs[1]).lower()) if len(gs) > 1 else None
        if not idx:
            unmatched.append(rec)
            if g.get("kingdom") and g.get("genus"):
                parts = rec["name"].split()
                tax = [g.get(k) or "" for k in ("kingdom", "phylum", "class", "order", "family")]
                if g.get("rank") == "SPECIES" and g.get("species"):
                    tax += g["species"].split()[:2]
                else:
                    tax += parts[:2]
                compute.append((rec, tax, rec["en"]))
            continue
    good = [c for c in idx if finite(c)]
    if not good:
        compute.append((rec, tol[idx[0]][0], tol[idx[0]][1]))
        continue
    recs.append(rec)
    cols.append(good)
print("to compute", len(compute))

print("taxa", len(seen), "matched", len(recs), "unmatched", len(unmatched))
by_group = collections.Counter(r["group"] for r in recs)
print(by_group)
um = sorted(unmatched, key=lambda r: -r["count"])
print("top unmatched:", [(r["name"], r["de"], r["count"]) for r in um[:40]])

# Gather embeddings (read the full matrix once in row blocks to keep memory low)
flat = sorted({c for idx in cols for c in idx})
pos = {c: k for k, c in enumerate(flat)}
sub = np.empty((768, len(flat)), np.float32)
flat_arr = np.array(flat)
for r0 in range(0, 768, 64):
    sub[r0:r0 + 64] = raw[r0:r0 + 64][:, flat_arr]
emb = np.empty((len(recs), 768), np.float32)
for k, idx in enumerate(cols):
    v = sub[:, [pos[c] for c in idx]].mean(axis=1)
    emb[k] = v / np.linalg.norm(v)

from txtemb import embed, prompt
extra = embed([prompt(t, c) for _, t, c in compute])
recs += [r for r, _, _ in compute]
emb = np.concatenate([emb, extra])
assert np.isfinite(emb).all()
print("final", len(recs))
np.savez("subset.npz", emb=emb, names=np.array([r["name"] for r in recs]),
         meta=np.array([json.dumps(r, ensure_ascii=False) for r in recs]))
json.dump(um, open("unmatched.json", "w"), ensure_ascii=False)
