"""Weltweite Artenliste für die App: Bildvektoren (TreeOfLife bzw. BioCLIP-2-Text), Namen, Warnhinweise.
Schreibt species.emb / species.tsv (gleiches Format wie bisher) nach OUT."""
import json, struct, sys, os, collections
import numpy as np
sys.path.insert(0, "/home/claude/nature")
OUT = sys.argv[1] if len(sys.argv) > 1 else "/home/claude/rucksack/app/src/main/assets/nature"
recs = json.load(open("world_records.json"))
gbif = json.load(open("gbif_world.json"))

# 1) bisherige europäische Vektoren
z = np.load("/home/claude/nature/subset.npz", allow_pickle=True)
eu_vec = {str(n): v for n, v in zip(z["names"], z["emb"].astype(np.float32))}
# 2) TreeOfLife
tol = json.load(open("/home/claude/nature/txt_emb_species.json"))
raw = np.load("/home/claude/nature/txt_emb_species.npy", mmap_mode="r")
by_bin = collections.defaultdict(list)
for i, (tax, common) in enumerate(tol):
    g, s = tax[5], tax[6]
    if g and s:
        by_bin[(g + " " + s.split()[0]).lower()].append(i)

vec = {}
need_tol = {}
compute = []
for r in recs:
    n = r["name"]
    if n in eu_vec:
        vec[n] = eu_vec[n]; continue
    idx = by_bin.get(n.lower())
    if not idx:
        g = gbif.get(n)
        if g and g[2] and g[2][5] and g[2][6]:
            idx = by_bin.get((g[2][5] + " " + g[2][6]).lower())
    if idx:
        need_tol[n] = idx
    else:
        compute.append(r)
print("records", len(recs), "eu", len(vec), "tol", len(need_tol), "compute", len(compute), flush=True)

cols = sorted({c for idx in need_tol.values() for c in idx})
pos = {c: k for k, c in enumerate(cols)}
sub = np.empty((768, len(cols)), np.float32)
ca = np.array(cols)
for r0 in range(0, 768, 32):
    sub[r0:r0 + 32] = raw[r0:r0 + 32][:, ca]
bad = 0
for n, idx in need_tol.items():
    m = sub[:, [pos[c] for c in idx]]
    ok = [k for k in range(m.shape[1]) if np.isfinite(m[:, k]).all() and np.linalg.norm(m[:, k]) > 0.5]
    if not ok:
        compute.append(next(r for r in recs if r["name"] == n)); bad += 1; continue
    v = m[:, ok].mean(axis=1)
    vec[n] = v / np.linalg.norm(v)
print("tol ok", len(need_tol) - bad, "compute now", len(compute), flush=True)

np.savez("vec_partial.npz", names=np.array(list(vec.keys())), emb=np.stack(list(vec.values())).astype(np.float32))
json.dump(compute, open("compute.json", "w"), ensure_ascii=False)
print("stage 1 done", flush=True)
