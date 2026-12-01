"""Write the species table for the app.

species.emb (little endian):
  "RKEM" | int32 version=1 | int32 N | int32 D
  float32 scale[N]   (row i = int8 row * scale[i], rows are unit length)
  float32 prior[N]   (log of European research-grade observation count)
  int8    data[N*D]
species.tsv: scientific \t german \t english \t group \t inat id \t danger note \t danger note (English)
"""
import json, struct, sys
import numpy as np

OUT = sys.argv[1] if len(sys.argv) > 1 else "/home/claude/rucksack/app/src/main/assets/nature"

# Bekannte giftige oder gefährliche Arten Mitteleuropas (kurze Hinweise für die App)
DANGER = {
    # Pilze
    "Amanita phalloides": "tödlich giftig",
    "Amanita virosa": "tödlich giftig",
    "Amanita verna": "tödlich giftig",
    "Amanita pantherina": "stark giftig",
    "Amanita muscaria": "giftig",
    "Amanita regalis": "giftig",
    "Cortinarius orellanus": "tödlich giftig (Nierenschäden, oft erst Tage später)",
    "Cortinarius rubellus": "tödlich giftig (Nierenschäden, oft erst Tage später)",
    "Galerina marginata": "tödlich giftig",
    "Lepiota brunneoincarnata": "tödlich giftig",
    "Lepiota subincarnata": "tödlich giftig",
    "Lepiota cristata": "giftig",
    "Pholiotina rugosa": "tödlich giftig",
    "Gyromitra esculenta": "stark giftig",
    "Inosperma erubescens": "stark giftig",
    "Collybia dealbata": "stark giftig",
    "Collybia rivulosa": "stark giftig",
    "Collybia phyllophila": "stark giftig",
    "Entoloma sinuatum": "giftig",
    "Paxillus involutus": "giftig",
    "Omphalotus olearius": "giftig",
    "Omphalotus illudens": "giftig",
    "Hypholoma fasciculare": "giftig",
    "Tricholoma pardinum": "giftig",
    "Rubroboletus satanas": "giftig",
    "Scleroderma citrinum": "giftig",
    "Agaricus xanthodermus": "giftig",
    "Russula emetica": "giftig",
    "Ramaria formosa": "giftig",
    "Chlorophyllum molybdites": "giftig",
    # Pflanzen
    "Aconitum napellus": "sehr stark giftig",
    "Aconitum lycoctonum": "sehr stark giftig",
    "Aconitum variegatum": "sehr stark giftig",
    "Colchicum autumnale": "tödlich giftig (Verwechslung mit Bärlauch)",
    "Convallaria majalis": "stark giftig (Verwechslung mit Bärlauch)",
    "Veratrum album": "stark giftig (Verwechslung mit Gelbem Enzian)",
    "Veratrum lobelianum": "stark giftig",
    "Atropa bella-donna": "stark giftig",
    "Conium maculatum": "tödlich giftig",
    "Cicuta virosa": "tödlich giftig",
    "Oenanthe crocata": "tödlich giftig",
    "Aethusa cynapium": "giftig",
    "Digitalis purpurea": "stark giftig",
    "Digitalis grandiflora": "stark giftig",
    "Digitalis lutea": "stark giftig",
    "Taxus baccata": "stark giftig",
    "Datura stramonium": "stark giftig",
    "Hyoscyamus niger": "stark giftig",
    "Arum maculatum": "giftig (Verwechslung mit Bärlauch)",
    "Daphne mezereum": "stark giftig",
    "Paris quadrifolia": "giftig",
    "Euonymus europaeus": "giftig",
    "Laburnum anagyroides": "stark giftig",
    "Laburnum alpinum": "stark giftig",
    "Nerium oleander": "stark giftig",
    "Ricinus communis": "stark giftig (Samen)",
    "Solanum dulcamara": "giftig",
    "Solanum nigrum": "giftig",
    "Helleborus niger": "giftig",
    "Helleborus foetidus": "giftig",
    "Helleborus viridis": "giftig",
    "Heracleum mantegazzianum": "Pflanzensaft verursacht bei Sonne schwere Hautverbrennungen",
    "Actaea spicata": "giftig",
    "Bryonia cretica": "giftig",
    "Bryonia alba": "giftig",
    "Ilex aquifolium": "Beeren giftig",
    "Lonicera xylosteum": "Beeren giftig",
    "Ligustrum vulgare": "Beeren giftig",
    "Viburnum opulus": "Beeren roh giftig",
    "Sambucus ebulus": "giftig (Verwechslung mit Schwarzem Holunder)",
    "Thuja occidentalis": "giftig",
    "Juniperus sabina": "stark giftig",
    "Narcissus pseudonarcissus": "giftig",
    "Mercurialis perennis": "giftig",
    "Chelidonium majus": "giftig",
    "Phytolacca americana": "giftig",
    "Prunus laurocerasus": "giftig",
    "Robinia pseudoacacia": "giftig",
    "Aesculus hippocastanum": "Samen giftig",
    "Ambrosia artemisiifolia": "Pollen lösen starke Allergien aus",
    # Tiere
    "Vipera berus": "Giftschlange",
    "Vipera aspis": "Giftschlange",
    "Vipera ammodytes": "Giftschlange",
    "Vipera ursinii": "Giftschlange",
    "Ixodes ricinus": "kann Borreliose und FSME übertragen",
    "Dermacentor reticulatus": "kann Krankheiten übertragen",
    "Thaumetopoea processionea": "Brennhaare reizen Haut, Augen und Atemwege stark",
    "Thaumetopoea pityocampa": "Brennhaare reizen Haut, Augen und Atemwege stark",
    "Cheiracanthium punctorium": "schmerzhafter Biss",
    "Latrodectus tredecimguttatus": "giftiger Biss",
    "Meloe proscarabaeus": "giftig – nicht anfassen",
    "Salamandra salamandra": "giftiges Hautsekret – nach Berühren Hände waschen",
    "Bufo bufo": "giftiges Hautsekret",
}

DANGER_EN = {
    "tödlich giftig": "deadly poisonous",
    "stark giftig": "highly poisonous",
    "giftig": "poisonous",
    "sehr stark giftig": "extremely poisonous",
    "tödlich giftig (Nierenschäden, oft erst Tage später)": "deadly poisonous (kidney damage, often only days later)",
    "tödlich giftig (Verwechslung mit Bärlauch)": "deadly poisonous (mistaken for wild garlic)",
    "stark giftig (Verwechslung mit Bärlauch)": "highly poisonous (mistaken for wild garlic)",
    "giftig (Verwechslung mit Bärlauch)": "poisonous (mistaken for wild garlic)",
    "stark giftig (Verwechslung mit Gelbem Enzian)": "highly poisonous (mistaken for great yellow gentian)",
    "stark giftig (Samen)": "highly poisonous (seeds)",
    "Pflanzensaft verursacht bei Sonne schwere Hautverbrennungen": "sap causes severe skin burns in sunlight",
    "Beeren giftig": "berries poisonous",
    "Beeren roh giftig": "berries poisonous when raw",
    "giftig (Verwechslung mit Schwarzem Holunder)": "poisonous (mistaken for elderberry)",
    "Samen giftig": "seeds poisonous",
    "Pollen lösen starke Allergien aus": "pollen causes strong allergies",
    "Giftschlange": "venomous snake",
    "kann Borreliose und FSME übertragen": "can transmit Lyme disease and tick-borne encephalitis",
    "kann Krankheiten übertragen": "can transmit diseases",
    "Brennhaare reizen Haut, Augen und Atemwege stark": "stinging hairs severely irritate skin, eyes and airways",
    "schmerzhafter Biss": "painful bite",
    "giftiger Biss": "venomous bite",
    "giftig – nicht anfassen": "poisonous – do not touch",
    "giftiges Hautsekret – nach Berühren Hände waschen": "poisonous skin secretion – wash hands after touching",
    "giftiges Hautsekret": "poisonous skin secretion",
}

GROUP_DE = {"Plantae": "Pflanze", "Fungi": "Pilz", "Aves": "Vogel", "Mammalia": "Säugetier",
            "Reptilia": "Reptil", "Amphibia": "Amphibie", "Insecta": "Insekt",
            "Arachnida": "Spinnentier", "Mollusca": "Weichtier", "Actinopterygii": "Fisch"}


def swiss(s: str) -> str:
    return s.replace("ß", "ss").replace("ẞ", "SS")


def clean(s: str) -> str:
    return " ".join(s.replace("\t", " ").split())


z = np.load("/home/claude/nature/subset.npz", allow_pickle=True)
emb = z["emb"].astype(np.float32)
emb /= np.linalg.norm(emb, axis=1, keepdims=True)
meta = [json.loads(m) for m in z["meta"]]
n, d = emb.shape
scale = (np.abs(emb).max(1) / 127).astype(np.float32)
q = np.clip(np.round(emb / scale[:, None]), -127, 127).astype(np.int8)
prior = np.log(np.array([m["count"] for m in meta], np.float32)).astype(np.float32)

import os
os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, "species.emb"), "wb") as f:
    f.write(b"RKEM" + struct.pack("<iii", 1, n, d))
    f.write(scale.astype("<f4").tobytes())
    f.write(prior.astype("<f4").tobytes())
    f.write(q.tobytes())

names = [m["name"] for m in meta]
found = set()
with open(os.path.join(OUT, "species.tsv"), "w", encoding="utf-8") as f:
    for m in meta:
        danger = DANGER.get(m["name"], "")
        if danger:
            found.add(m["name"])
        danger_en = DANGER_EN[danger] if danger else ""
        f.write("\t".join([clean(m["name"]), clean(swiss(m["de"])), clean(m["en"]),
                           GROUP_DE.get(m["group"], m["group"]), str(m["id"]), danger, danger_en]) + "\n")

print("rows", n, "dim", d, "danger matched", len(found), "of", len(DANGER))
print("danger not in list:", sorted(set(DANGER) - found))
