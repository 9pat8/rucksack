"""Check the int8 ONNX encoder + int8 species table with Android-like preprocessing."""
import json, sys, time
import numpy as np, onnxruntime as ort
from PIL import Image

MEAN = np.array([0.48145466, 0.4578275, 0.40821073], np.float32)
STD = np.array([0.26862954, 0.26130258, 0.27577711], np.float32)
ALPHA = 0.5


def prep(path, method):
    im = Image.open(path).convert("RGB")
    w, h = im.size
    s = 224 / min(w, h)
    nw, nh = max(224, round(w * s)), max(224, round(h * s))
    im = im.resize((nw, nh), method)
    l, t = (nw - 224) // 2, (nh - 224) // 2
    im = im.crop((l, t, l + 224, t + 224))
    a = (np.asarray(im, np.float32) / 255 - MEAN) / STD
    return a.transpose(2, 0, 1)[None]


model = sys.argv[1] if len(sys.argv) > 1 else "vision_int8.onnx"
method = {"box": Image.BOX, "bicubic": Image.BICUBIC, "bilinear": Image.BILINEAR}[sys.argv[2] if len(sys.argv) > 2 else "box"]
so = ort.SessionOptions(); so.intra_op_num_threads = 2
sess = ort.InferenceSession(model, so, providers=["CPUExecutionProvider"])

z = np.load("species_int8.npz", allow_pickle=True)
q, sc = z["q"].astype(np.float32), z["scale"]
emb = q * sc[:, None]
names = list(z["names"]); prior = z["prior"]

meta = json.load(open("img/meta.json"))
extra = [{"file": "/home/claude/testdata/img/Allium_ursinum_003.JPG", "truth": "Allium ursinum"},
         {"file": "/home/claude/testdata/img/baerlauch_896.jpg", "truth": "Allium ursinum"}]
t1 = t5 = 0; tt = 0
for m in extra + meta:
    x = prep(m["file"], method)
    t0 = time.time(); f = sess.run(None, {"pixels": x})[0][0]; tt += time.time() - t0
    logits = 100 * (emb @ f) + ALPHA * prior
    p = np.exp(logits - logits.max()); p /= p.sum()
    idx = np.argsort(-p)[:5]
    preds = [names[i] for i in idx]
    t1 += preds[0] == m["truth"]; t5 += m["truth"] in preds
n = len(meta) + len(extra)
print(f"{model} {sys.argv[2:]}: top1 {t1}/{n} top5 {t5}/{n} avg {tt/n:.2f}s")
