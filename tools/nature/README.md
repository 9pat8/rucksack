# Artenliste für die Arterkennung

Reihenfolge (Python 3, `pip install torch open_clip_torch onnx onnxruntime numpy pillow`):

1. `fetch_inat.py 5` – Arten mit mindestens 5 geprüften Beobachtungen in Europa (iNaturalist, deutsche Namen)
2. `gbif_match.py` – Namen, die TreeOfLife nicht kennt, über GBIF auflösen
3. `build_subset.py` – Text-Vektoren aus `txt_emb_species.npy` (TreeOfLife-200M) zuordnen, fehlende mit `txtemb.py` berechnen
4. `build_assets.py` – schreibt `app/src/main/assets/nature/species.emb` und `species.tsv` (inkl. Warnhinweise)

Benötigt `txt_emb_species.json/.npy` aus `huggingface.co/datasets/imageomics/TreeOfLife-200M/embeddings`
und BioCLIP 2 (`huggingface.co/imageomics/bioclip-2`) im Ordner `bioclip2/`.

`prep_ref.py` ist die Referenz für die Bildvorverarbeitung der App, `export_onnx.py` zeigt den
Export des Bild-Teils nach ONNX (int8), `test_onnx.py` prüft Modell und Artenliste mit Testfotos.

## Essbare Arten (`world/edible_world.py`)

Läuft nach `write_assets.py` und ergänzt `species.tsv` um Spalte 8 (`e` = essbar) und Spalte 9 (Produktnamen je
Sprache, z.B. `de=Haselnuss|en=hazelnut|…`). Quelle: Wikidata (CC0) – Pilze über den Speisewert (P789), Pflanzen
über Naturprodukte (P1582) mit eindeutiger Lebensmittel-Klasse oder die Verwendung (P366) Gemüse/Obst/Nuss/Gewürz.
Die allgemeine Verwendung «Lebensmittel» ist zu ungenau (führt z.B. Rizinus und Gelben Oleander) und zählt nicht.
Dazu eine Sperrliste, Gattungen mit tödlichen Doppelgängern (Wulstlinge, Schleierlinge, Rötlinge …) und eine kleine
Ergänzungsliste häufiger Wildpflanzen. Arten mit schwerem Warnhinweis sind nie essbar. Pilze mit Wikidata-Wert
«giftig»/«tödlich» bekommen einen Warnhinweis, falls noch keiner da ist. Abfragen werden in `world/edible_cache/` gespeichert.
