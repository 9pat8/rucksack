"""Essbare Arten (Pflanzen, Pilze) und zusätzliche Giftpilz-Hinweise in species.tsv eintragen.

Läuft NACH write_assets.py. Schreibt species.tsv neu mit zwei weiteren Spalten:
  7: «e» = essbar (Teile davon werden gegessen), sonst leer
  8: Name des essbaren Produkts in mehreren Sprachen, z.B. «de=Himbeere|en=raspberry|fr=framboise»

Quellen (Wikidata, CC0):
  - Pilze: Eigenschaft P789 (Speisewert). Essbar nur bei «essbar»/«Speisepilz» und ohne jeden Gift-Wert.
    Giftig/tödlich/psychoaktiv ergänzt fehlende Warnhinweise.
  - Pflanzen: P1582 (Naturprodukt des Taxons) mit eindeutiger Lebensmittel-Klasse (Obst, Gemüse, Nuss, Gewürz …)
    oder P366 (Verwendung) = Gemüse/Obst/Nuss/Gewürz. «Lebensmittel» allgemein ist zu ungenau und zählt nicht.
Dazu eine Sperrliste (giftige oder heikle Arten, die Wikidata trotzdem als Nahrung führt), Gattungen mit
tödlichen Doppelgängern (z.B. Wulstlinge) und eine kleine Ergänzungsliste häufiger Wildpflanzen.
Arten mit schwerem Warnhinweis (tödlich, stark giftig) gelten nie als essbar.

Aufruf: python3 edible_world.py [species.tsv] [cache-ordner]
"""
import json, os, re, sys, time, urllib.parse, urllib.request

TSV = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "../../../app/src/main/assets/nature/species.tsv")
CACHE = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(__file__), "edible_cache")
UA = "RucksackBuild/0.10 (offline survival app; build script)"
LANGS = ["de", "en", "zh", "hi", "es", "ar", "fr", "bn", "pt", "ru"]


def sparql(name, query):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, name + ".json")
    if os.path.exists(path):
        return json.load(open(path))["results"]["bindings"]
    for attempt in range(6):
        req = urllib.request.Request("https://query.wikidata.org/sparql",
                                     data=urllib.parse.urlencode({"query": query}).encode(),
                                     headers={"User-Agent": UA, "Accept": "application/sparql-results+json"})
        try:
            body = urllib.request.urlopen(req, timeout=290).read()
            open(path, "wb").write(body)
            return json.loads(body)["results"]["bindings"]
        except Exception as e:  # 429/502/504: warten
            print("SPARQL", name, e, file=sys.stderr)
            time.sleep(30 * (attempt + 1))
    raise SystemExit("Wikidata nicht erreichbar")


def q(b, k):
    return b[k]["value"].rsplit("/", 1)[-1]


# --- Pilze ---------------------------------------------------------------
F_EDIBLE = {"Q654236", "Q19888517"}            # essbar, Speisepilz
F_COOK = "Q62102033"                           # essbar nach Kochen
F_DEADLY = {"Q19888591"}
F_POISON = {"Q359511", "Q1169875"}             # giftig, psychoaktiv
F_BAD = F_DEADLY | F_POISON | {"Q19888537", "Q19888579", "Q4317894"}  # + Vorsicht, allergen, ungeniessbar

# Gattungen mit tödlichen Arten oder Doppelgängern: nie als essbar führen
F_GENUS_BLOCK = {"Amanita", "Cortinarius", "Entoloma", "Lepiota", "Galerina", "Inocybe", "Gyromitra", "Helvella", "Verpa",
                 "Scleroderma", "Pisolithus", "Rubroboletus", "Panaeolus", "Psilocybe", "Mycena", "Cystoderma", "Clathrus",
                 "Mutinus", "Trametes", "Earliella", "Otidea", "Limacella", "Leucocybe", "Conocybe", "Pholiotina", "Hebeloma",
                 "Omphalotus", "Paxillus", "Clitocybe"}
F_BLOCK = {"Pleurocybella porrigens", "Tricholoma equestre", "Coprinopsis atramentaria", "Thelephora vialis"}
# nur gekocht essbar (roh giftig): Hinweis ergänzen
F_RAW_TOXIC_GENUS = {"Morchella", "Armillaria", "Desarmillaria", "Peziza", "Suillellus"}

# --- Pflanzen ------------------------------------------------------------
P_FOOD_CLASSES = set("""Q3314483 Q42527 Q11004 Q16128920 Q20134 Q20136 Q2574750 Q844144 Q3320037 Q11009 Q379813 Q2349698
Q140646522 Q736427 Q1470762 Q1436715 Q2995529 Q5881191 Q41274 Q145150 Q3173962 Q4692249 Q1429336 Q137373435 Q133781336
Q135684539 Q506139 Q3143131 Q188748 Q183319""".split())
P_USES = {"Q11004", "Q3314483", "Q42527", "Q3320037", "Q20136", "Q20134", "Q1470762"}

# Giftig, krebserregend oder nur mit Fachwissen essbar – obwohl Wikidata sie als Nahrung führt
P_BLOCK = set("""Aesculus glabra;Clematis vitalba;Rhamnus cathartica;Rhododendron simsii;Ruta graveolens;Papaver somniferum;
Artemisia absinthium;Phytolacca acinosa;Pteridium aquilinum;Pteridium revolutum;Acorus calamus;Acorus gramineus;
Blighia sapida;Strychnos spinosa;Dioscorea bulbifera;Dioscorea cirrhosa;Lupinus albus;Senecio scandens;Leucaena leucocephala;
Ginkgo biloba;Plumeria obtusa;Plumeria rubra;Ardisia crenata;Pinellia pedatisecta;Alocasia macrorrhizos;Lasia spinosa;
Cassia fistula;Senna obtusifolia;Senna tora;Senna siamea;Erythrina americana;Sapindus saponaria;Schinus terebinthifolia;
Schinus molle;Clerodendrum bungei;Clerodendrum japonicum;Campsis grandiflora;Hoya carnosa;Leycesteria formosa;
Ephedra intermedia;Areca catechu;Nymphoides peltata;Citrullus colocynthis;Pedicularis resupinata;Periploca sepium;
Cynanchum chinense;Cynanchum thesioides;Marsdenia tinctoria;Paederia foetida;Thunbergia grandiflora;Kummerowia stipulacea;
Kummerowia striata;Lindera communis;Liquidambar formosana;Bischofia javanica;Gmelina arborea;Oroxylum indicum;
Premna serratifolia;Urera baccifera;Trichostigma octandrum;Pisonia grandis;Homonoia riparia;Floscopa scandens;
Claoxylon indicum;Glochidion rubrum;Acalypha australis;Achyranthes aspera;Dichondra repens;Dicliptera chinensis;
Sigesbeckia orientalis;Pluchea indica;Elephantopus scaber;Eclipta prostrata;Scoparia dulcis;Phyllanthus urinaria;
Lobelia nummularia;Hydrocotyle sibthorpioides;Cissus repens;Ampelopteris prolifera;Blechnum orientale;Cibotium barometz;
Lygodium japonicum;Osmunda japonica;Polygonatum odoratum;Tacca chantrieri;Bletilla striata;Juniperus phoenicea;
Juniperus deppeana;Solanum americanum;Solanum erianthum;Vicia cracca;Vicia sepium;Vicia sativa;Vicia unijuga;
Artemisia vulgaris;Artemisia argyi;Artemisia indica;Artemisia integrifolia;Artemisia abrotanum;Aralia armata;
Kalopanax septemlobus;Eleutherococcus trifoliatus;Ludwigia adscendens;Ludwigia octovalvis;Melastoma malabathricum;
Cassytha filiformis;Erigeron canadensis;Galinsoga parviflora;Bidens pilosa;Crassocephalum crepidioides;Syneilesis aconitifolia;
Hemisteptia lyrata;Senecio vulgaris;Azadirachta indica;Murraya paniculata;Jasminum sambac;Woodfordia fruticosa;
Vitex agnus-castus;Morinda citrifolia;Pseuderanthemum carruthersii;Strobilanthes cusia;Rotheca serrata;Sanicula chinensis;
Patrinia scabiosifolia;Potentilla chinensis;Potentilla supina;Orostachys malacophylla;Smilax glabra;Smilax riparia;
Pouzolzia zeylanica;Debregeasia orientalis;Trema orientale;Sphenoclea zeylanica;Limnophila rugosa;Antidesma montanum;
Fadogia homblei;Carissa carandas;Clausena excavata;Kleinhovia hospita;Staphylea bumalda;Ficus fistulosa;Ficus virens;
Ficus altissima;Thysanolaena latifolia;Tagetes lucida;Tagetes erecta;Lantana camara;Melia azedarach;Ricinus communis;
Cascabela thevetia;Datura stramonium;Hyoscyamus niger;Robinia pseudoacacia;Solanum nigrum""".replace("\n", "").split(";"))

# Häufige Wildpflanzen, die Wikidata (noch) nicht als Nahrung führt
P_ADD = set("""Urtica dioica;Urtica urens;Rosa canina;Rubus fruticosus;Rubus armeniacus;Rubus saxatilis;Crataegus monogyna;
Crataegus laevigata;Oxalis acetosella;Plantago lanceolata;Bellis perennis;Galium aparine;Lamium album;Trifolium pratense;
Trifolium repens;Viola odorata;Fragaria viridis;Cornus mas;Mentha aquatica;Mentha arvensis;Mentha longifolia;Allium vineale;
Lapsana communis;Silene vulgaris;Bistorta officinalis;Sanguisorba minor;Prunus padus;Sambucus nigra;Sorbus aucuparia;
Berberis vulgaris;Hippophae rhamnoides;Vaccinium uliginosum;Ribes nigrum;Ribes alpinum;Malus sylvestris;Pyrus pyraster;
Tilia platyphyllos;Rumex scutatus;Cardamine pratensis;Barbarea vulgaris;Nasturtium officinale;Stellaria media""".replace("\n", "").split(";"))

# Hinweise aus den vorhandenen Texten (schon übersetzt)
RAW = ("Roh giftig", "poisonous when raw")
BERRIES_RAW = ("Beeren roh giftig", "berries poisonous when raw")
LEAVES = ("Blätter giftig – nur Stiele essen", "leaves poisonous – eat only the stalks")
P_NOTE = {
    "Phaseolus vulgaris": RAW, "Phaseolus coccineus": RAW, "Phaseolus acutifolius": RAW, "Phaseolus lunatus": RAW,
    "Lablab purpureus": RAW, "Colocasia esculenta": RAW, "Xanthosoma sagittifolium": RAW, "Matteuccia struthiopteris": RAW,
    "Quercus robur": RAW, "Quercus mongolica": RAW, "Fagus sylvatica": RAW,
    "Sambucus nigra": BERRIES_RAW, "Sorbus aucuparia": BERRIES_RAW,
    "Rheum rhabarbarum": LEAVES, "Rheum rhaponticum": LEAVES,
}
SEVERE = re.compile(r"tödlich|stark giftig|sehr giftig|hochgiftig|lebensgefährlich|nicht anfassen|nie essen", re.I)


def main():
    rows = [l.rstrip("\n").split("\t") for l in open(TSV, encoding="utf-8")]
    for r in rows:
        r.extend([""] * (9 - len(r)))
        r[7] = r[8] = ""
    by_name = {r[0]: r for r in rows}

    fungi = {}
    for b in sparql("fungi", "SELECT ?name ?v WHERE { ?t wdt:P789 ?v ; wdt:P225 ?name . }"):
        fungi.setdefault(b["name"]["value"], set()).add(q(b, "v"))

    prod_cls, prod_tax = {}, {}
    for b in sparql("prod", "SELECT ?prod ?name ?cls WHERE { ?prod wdt:P1582 ?taxon . ?taxon wdt:P225 ?name . "
                            "OPTIONAL { ?prod wdt:P31|wdt:P279 ?cls . } }"):
        p = q(b, "prod")
        prod_cls.setdefault(p, set()).add(q(b, "cls") if "cls" in b else "")
        prod_tax.setdefault(p, set()).add(b["name"]["value"])
    food_prods = {p for p, c in prod_cls.items() if c & P_FOOD_CLASSES}

    uses = set()
    vals = " ".join("wd:" + u for u in sorted(P_USES))
    for b in sparql("use", "SELECT ?name ?u WHERE { VALUES ?u { %s } ?t wdt:P366 ?u ; wdt:P225 ?name . }" % vals):
        if q(b, "u") in P_USES:
            uses.add(b["name"]["value"])

    # Produktnamen: zuerst alles aus dem Zwischenspeicher, dann Fehlendes nachladen
    labels = {}
    def add_labels(bindings):
        for b in bindings:
            labels.setdefault(q(b, "p"), {})[b["l"]["xml:lang"]] = b["l"]["value"]
    if os.path.isdir(CACHE):
        for fn in sorted(os.listdir(CACHE)):
            if fn.startswith("labels"):
                add_labels(json.load(open(os.path.join(CACHE, fn)))["results"]["bindings"])
    ids = sorted(p for p in food_prods if p not in labels)
    langs = ",".join("'%s'" % l for l in LANGS)
    for i in range(0, len(ids), 400):
        part = " ".join("wd:" + x for x in ids[i:i + 400])
        add_labels(sparql("labels_%s_%d" % (ids[0], i // 400),
                          "SELECT ?p ?l WHERE { VALUES ?p { %s } ?p rdfs:label ?l . FILTER(lang(?l) IN (%s)) }" % (part, langs)))

    stats = dict(fungi_edible=0, fungi_warn=0, plants_edible=0, notes=0)

    # Pilze
    for name, v in fungi.items():
        r = by_name.get(name)
        if not r or r[3] != "Pilz":
            continue
        if not r[5]:
            if v & F_DEADLY:
                r[5], r[6] = "tödlich giftig", "deadly poisonous"; stats["fungi_warn"] += 1
            elif v & F_POISON:
                r[5], r[6] = "giftig", "poisonous"; stats["fungi_warn"] += 1
        genus = name.split()[0]
        if not (v & F_EDIBLE) or (v & F_BAD) or r[5] or genus in F_GENUS_BLOCK or name in F_BLOCK:
            continue
        r[7] = "e"; stats["fungi_edible"] += 1
        if F_COOK in v or genus in F_RAW_TOXIC_GENUS:
            r[5], r[6] = RAW

    # Pflanzen
    products = {}
    for p in food_prods:
        for t in prod_tax[p]:
            products.setdefault(t, []).append(p)
    candidates = (set(products) | uses | P_ADD) - P_BLOCK
    for name in candidates:
        r = by_name.get(name)
        if not r or r[3] != "Pflanze":
            continue
        if name in P_NOTE and not r[5]:
            r[5], r[6] = P_NOTE[name]; stats["notes"] += 1
        if r[5] and SEVERE.search(r[5]):
            continue
        r[7] = "e"; stats["plants_edible"] += 1
        # bis zu zwei Produktnamen, kürzeste zuerst (meist das eigentliche Lebensmittel)
        prods = sorted((labels.get(p, {}) for p in products.get(name, [])), key=lambda d: len(d.get("en", "~" * 99)))[:2]
        prods = [d for d in prods if d.get("en")]
        if prods:
            parts = []
            for l in LANGS:
                # nur Namen in dieser Sprache; fehlen alle, die englischen
                vals_l = [d[l] for d in prods if d.get(l)] or [d["en"] for d in prods]
                txt = ", ".join(dict.fromkeys(v.replace("|", "/").replace("\t", " ") for v in vals_l))
                parts.append(l + "=" + txt)
            r[8] = "|".join(parts)

    with open(TSV, "w", encoding="utf-8") as f:
        for r in rows:
            f.write("\t".join(r).rstrip("\t") + "\n")
    print(stats)


if __name__ == "__main__":
    main()
