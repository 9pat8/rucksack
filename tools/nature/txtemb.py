"""Compute BioCLIP 2 text embeddings in the same format as TreeOfLife's txt_emb_species.npy."""
import numpy as np, torch, torch.nn.functional as F, open_clip

torch.set_num_threads(2)
_model = None
_tok = None


def load():
    global _model, _tok
    if _model is None:
        _model, _, _ = open_clip.create_model_and_transforms("local-dir:/home/claude/nature/bioclip2")
        _model.eval()
        _tok = open_clip.get_tokenizer("local-dir:/home/claude/nature/bioclip2")
    return _model, _tok


def prompt(taxonomy, common):
    name = " ".join(taxonomy)
    if common:
        name += " with common name " + common
    return f"an image of {name}."


@torch.no_grad()
def embed(prompts, batch=64):
    model, tok = load()
    out = []
    for i in range(0, len(prompts), batch):
        f = model.encode_text(tok(prompts[i:i + batch]))
        out.append(F.normalize(f, dim=1).numpy())
    return np.concatenate(out) if out else np.zeros((0, 768), np.float32)


if __name__ == "__main__":
    import json, random
    tol = json.load(open("txt_emb_species.json"))
    raw = np.load("txt_emb_species.npy", mmap_mode="r")
    random.seed(1)
    idx = random.sample(range(len(tol)), 40) + [544589]
    mine = embed([prompt(tol[i][0], tol[i][1]) for i in idx])
    ref = np.stack([raw[:, i] for i in idx])
    cos = (mine * ref).sum(1) / np.linalg.norm(ref, axis=1)
    print("cos min/mean", cos.min(), cos.mean())
    print([tol[i] for i, c in zip(idx, cos) if c < 0.99][:5])
