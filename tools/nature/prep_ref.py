"""Reference implementation of the app's preprocessing (same algorithm as Preprocess.kt)."""
import math
import numpy as np

SIZE = 224
MEAN = np.array([0.48145466, 0.4578275, 0.40821073], np.float32)
STD = np.array([0.26862954, 0.26130258, 0.27577711], np.float32)


def weights(src, dst):
    """List of (start, [weights]) per output index; area average for shrinking, bilinear for growing."""
    s = src / dst
    out = []
    for i in range(dst):
        if s >= 1:
            a, b = i * s, (i + 1) * s
            j0, j1 = int(math.floor(a)), min(src, int(math.ceil(b)))
            w = [max(0.0, min(j + 1, b) - max(j, a)) for j in range(j0, j1)]
            tot = sum(w)
            out.append((j0, [x / tot for x in w]))
        else:
            c = (i + 0.5) * s - 0.5
            j0 = int(math.floor(c))
            t = c - j0
            lo, hi = max(0, min(src - 1, j0)), max(0, min(src - 1, j0 + 1))
            if lo == hi:
                out.append((lo, [1.0]))
            else:
                out.append((lo, [1 - t, t]))
    return out


def to_tensor(rgb):  # rgb: (h, w, 3) uint8
    h, w, _ = rgb.shape
    side = min(w, h)
    x0, y0 = (w - side) // 2, (h - side) // 2
    crop = rgb[y0:y0 + side, x0:x0 + side].astype(np.float32)
    ws = weights(side, SIZE)
    tmp = np.zeros((side, SIZE, 3), np.float32)
    for i, (j0, w_) in enumerate(ws):
        tmp[:, i] = np.tensordot(np.array(w_, np.float32), crop[:, j0:j0 + len(w_)], axes=([0], [1]))
    out = np.zeros((SIZE, SIZE, 3), np.float32)
    for i, (j0, w_) in enumerate(ws):
        out[i] = np.tensordot(np.array(w_, np.float32), tmp[j0:j0 + len(w_)], axes=([0], [0]))
    out = (out / 255 - MEAN) / STD
    return out.transpose(2, 0, 1)[None].astype(np.float32)


def synthetic(w=500, h=300):
    y, x = np.mgrid[0:h, 0:w]
    r = (x * 7 + y * 3) % 256
    g = (x * x // 13 + y * 5) % 256
    b = ((x // 10) * (y // 10) * 11) % 256
    return np.stack([r, g, b], -1).astype(np.uint8)


if __name__ == "__main__":
    import sys, json, onnxruntime as ort
    from PIL import Image
    t = to_tensor(synthetic())
    pts = [(0, 0, 0), (1, 10, 20), (2, 100, 50), (0, 223, 223), (1, 112, 0), (2, 5, 200), (0, 77, 133), (1, 200, 17)]
    print("synthetic", [(c, y, x, round(float(t[0, c, y, x]), 5)) for c, y, x in pts])
    t2 = to_tensor(synthetic(150, 100))
    print("synthetic-up", [(c, y, x, round(float(t2[0, c, y, x]), 5)) for c, y, x in pts])
    if len(sys.argv) > 1:
        so = ort.SessionOptions(); so.intra_op_num_threads = 2
        s = ort.InferenceSession(sys.argv[1], so); n = s.get_inputs()[0].name
        z = np.load("species_int8.npz", allow_pickle=True)
        emb = z["q"].astype(np.float32) * z["scale"][:, None]; names = list(z["names"]); prior = z["prior"]
        meta = json.load(open("img/meta.json")) + [
            {"file": "/home/claude/testdata/img/Allium_ursinum_003.JPG", "truth": "Allium ursinum"},
            {"file": "/home/claude/testdata/img/baerlauch_896.jpg", "truth": "Allium ursinum"}]
        t1 = t5 = 0; sims = []
        for m in meta:
            f = s.run(None, {n: to_tensor(np.asarray(Image.open(m["file"]).convert("RGB")))})[0].reshape(-1)
            f /= np.linalg.norm(f)
            cos = emb @ f; lg = 100 * cos + 0.5 * prior
            idx = np.argsort(-lg)[:5]; p = [names[i] for i in idx]
            t1 += p[0] == m["truth"]; t5 += m["truth"] in p; sims.append(float(cos.max()))
        print(f"top1 {t1}/{len(meta)} top5 {t5}/{len(meta)} best-sim min {min(sims):.3f} median {np.median(sims):.3f}")
