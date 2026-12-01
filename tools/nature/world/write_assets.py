"""species.emb / species.tsv aus world_emb.npz + world_keep.json schreiben (mit Warnhinweisen)."""
import json, struct, sys, os
import numpy as np
sys.path.insert(0, "/home/claude/nature")
OUT = sys.argv[1] if len(sys.argv) > 1 else "/home/claude/rucksack/app/src/main/assets/nature"
src = open("/home/claude/nature/build_assets.py").read()
ns = {}
exec(src.split("def swiss")[0].split('OUT = ')[0] + "\n" + src[src.index("DANGER = {"):src.index("def swiss")], ns)
DANGER, DANGER_EN, GROUP_DE = ns["DANGER"], ns["DANGER_EN"], dict(ns["GROUP_DE"], Marine="Meerestier")
from danger_world import DANGER_WORLD
def swiss(s): return s.replace("ß", "ss").replace("ẞ", "SS")
def clean(s): return " ".join(s.replace("\t", " ").split())
z = np.load("world_emb.npz", allow_pickle=True)
emb = z["emb"]; names = [str(x) for x in z["names"]]
keep = json.load(open("world_keep.json"))
assert [r["name"] for r in keep] == names
n, d = emb.shape
scale = (np.abs(emb).max(1) / 127).astype(np.float32)
q = np.clip(np.round(emb / scale[:, None]), -127, 127).astype(np.int8)
prior = np.log(np.array([max(r["count"], 1) for r in keep], np.float32)).astype(np.float32)
os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, "species.emb"), "wb") as f:
    f.write(b"RKEM" + struct.pack("<iii", 1, n, d))
    f.write(scale.astype("<f4").tobytes()); f.write(prior.astype("<f4").tobytes()); f.write(q.tobytes())
found_eu = set(); found_w = set()
with open(os.path.join(OUT, "species.tsv"), "w", encoding="utf-8") as f:
    for r in keep:
        de_d = DANGER.get(r["name"], ""); en_d = DANGER_EN[de_d] if de_d else ""
        if de_d: found_eu.add(r["name"])
        elif r["name"] in DANGER_WORLD:
            de_d, en_d = DANGER_WORLD[r["name"]]; found_w.add(r["name"])
        f.write("\t".join([clean(r["name"]), clean(swiss(r["de"])), clean(r["en"]),
                           GROUP_DE.get(r["group"], r["group"]), str(r["id"]), de_d, en_d]) + "\n")
print("rows", n, "danger eu", len(found_eu), "of", len(DANGER), "world", len(found_w), "of", len(DANGER_WORLD))
print("world danger missing:", sorted(set(DANGER_WORLD) - found_w - found_eu))
