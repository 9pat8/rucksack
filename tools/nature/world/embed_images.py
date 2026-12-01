import json, numpy as np, onnxruntime as ort, sys
sys.path.insert(0, "/home/claude/nature")
from PIL import Image
MEAN = np.array([0.48145466, 0.4578275, 0.40821073], np.float32)
STD = np.array([0.26862954, 0.26130258, 0.27577711], np.float32)
def prep(path):
    im = Image.open(path).convert("RGB")
    w, h = im.size; s = 224 / min(w, h)
    nw, nh = max(224, round(w * s)), max(224, round(h * s))
    im = im.resize((nw, nh), Image.BOX)
    l, t = (nw - 224) // 2, (nh - 224) // 2
    im = im.crop((l, t, l + 224, t + 224))
    a = (np.asarray(im, np.float32) / 255 - MEAN) / STD
    return a.transpose(2, 0, 1)[None]
so = ort.SessionOptions(); so.intra_op_num_threads = 4
sess = ort.InferenceSession("/home/claude/nature/mirrors/chichama.onnx", so, providers=["CPUExecutionProvider"])
inp = sess.get_inputs()[0].name
eu = json.load(open("/home/claude/nature/img/meta.json"))
for m in eu: m["file"] = "/home/claude/nature/" + m["file"]; m["set"] = "eu"
wo = json.load(open("img/meta.json"))
for m in wo: m["file"] = "/home/claude/world/" + m["file"]; m["set"] = "world"
allm = eu + wo
feats = []
for m in allm:
    f = sess.run(None, {inp: prep(m["file"])})[0][0]
    feats.append(f / np.linalg.norm(f))
np.savez("test_feats.npz", f=np.stack(feats))
json.dump(allm, open("test_meta.json", "w"))
print(len(allm))
