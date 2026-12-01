"""Texte, die nicht direkt in tr("…", "…") stehen: Aufzählungen, Kontinente, Tiergruppen, KI-Modelle, Warnhinweise."""
import json, os, re
J = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/java/app/rucksack/")
A = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/assets/")
out = set()
src = open(J + "ui/Root.kt").read()
out |= {m.group(2) for m in re.finditer(r'^\s+[A-Z]+\("([^"]+)", "([^"]+)", ', src, re.M)}
src = open(J + "places/Places.kt").read()
out |= {m.group(2) for m in re.finditer(r'^\s+[A-Z]+\("[a-z]", [\d.]+f, 0x[0-9A-Fa-f]+\.toInt\(\), "([^"]+)", "([^"]+)"\)', src, re.M)}
src = open(J + "ui/SpeciesUi.kt").read()
out |= {m.group(2) for m in re.finditer(r'^\s+[A-Z_]+\("([^"]+)", "([^"]+)", (?:true, |false, )?\{', src, re.M)}
src = open(J + "maps/Regions.kt").read()
for m in re.finditer(r'\n\s+"([^"]+)" to "([^"]+)"\),', src):   # zweites Paar je Detailstufe = englisch
    out |= {m.group(1), m.group(2)}
out |= set(re.findall(r'"[^"]+" -> "([^"]+)"', src))
src = open(J + "nature/SpeciesTable.kt").read()
out |= set(re.findall(r'"[^"]+" to "([^"]+)"', src[src.index("GROUP_EN"):]))
src = open(J + "ai/Models.kt").read()
out |= set(re.findall(r'descriptionEn = "([^"]+)"', src))
for line in open(A + "nature/species.tsv", encoding="utf-8"):
    c = line.rstrip("\n").split("\t")
    if len(c) > 6 and c[6]:
        out.add(c[6])
s = json.load(open("strings.json"))
have = {r["en"] for r in s}
add = sorted(x.replace("{", "{{").replace("}", "}}") for x in out if x.replace("{", "{{").replace("}", "}}") not in have)
s += [{"en": x, "de": None, "files": ["extras"]} for x in add]
json.dump(s, open("strings.json", "w"), ensure_ascii=False, indent=1)
print(len(add), "zusätzlich,", len(s), "insgesamt")
print(add[:30])
