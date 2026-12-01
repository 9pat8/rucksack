"""Stufe 2: fehlende Vektoren mit dem Text-Teil von BioCLIP 2 berechnen, dann alles zusammenführen."""
import json, sys
import numpy as np
sys.path.insert(0, "/home/claude/nature")
recs = json.load(open("world_records.json"))
gbif = json.load(open("gbif_world.json"))
compute = json.load(open("compute.json"))
from txtemb import embed, prompt
z = np.load("vec_partial.npz", allow_pickle=True)
vec = {str(n): v for n, v in zip(z["names"], z["emb"])}
def taxonomy(r):
    g = gbif.get(r["name"])
    if g and g[2] and any(g[2][:5]):
        t = list(g[2][:5]) + r["name"].split()[:2]
    else:
        t = r["name"].split()[:2]
    return [x for x in t if x]
prompts = [prompt(taxonomy(r), r["en"]) for r in compute]
extra = embed(prompts, batch=128)
for r, v in zip(compute, extra):
    vec[r["name"]] = v / np.linalg.norm(v)

keep = [r for r in recs if r["name"] in vec]
emb = np.stack([vec[r["name"]] for r in keep]).astype(np.float32)
emb /= np.linalg.norm(emb, axis=1, keepdims=True)
assert np.isfinite(emb).all()
np.savez("world_emb.npz", emb=emb, names=np.array([r["name"] for r in keep]))
json.dump(keep, open("world_keep.json", "w"), ensure_ascii=False)
print("final", len(keep), flush=True)
