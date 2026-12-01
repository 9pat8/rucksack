"""tr/<lang>.txt (Index|Übersetzung) prüfen und als assets/i18n/<lang>.json schreiben."""
import json, re, sys, os
s = json.load(open("strings.json"))
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/assets/i18n")
os.makedirs(OUT, exist_ok=True)
ok_all = True
for lang in sys.argv[1:]:
    lines = [l.rstrip("\n") for l in open(f"tr/{lang}.txt", encoding="utf-8") if l.strip()]
    got = {}
    for l in lines:
        i, _, t = l.partition("|")
        got[int(i)] = t.replace("\\n", "\n")
    problems = []
    missing = [i for i in range(len(s)) if i not in got]
    if missing: problems.append(f"fehlt: {missing[:20]}")
    extra = [i for i in got if i >= len(s)]
    if extra: problems.append(f"zu viel: {extra}")
    table = {}
    for i, r in enumerate(s):
        if i not in got: continue
        en, t = r["en"], got[i]
        # Leerzeichen am Rand wie im englischen Text (gehen beim Schreiben der Dateien leicht verloren)
        t = t.strip(" ")
        if en.startswith(" "): t = " " + t
        if en.endswith(" "): t = t + " "
        ph_en = sorted(re.findall(r"\{\d+\}", en)); ph_t = sorted(re.findall(r"\{\d+\}", t))
        if ph_en != ph_t: problems.append(f"{i}: Platzhalter {ph_en} vs {ph_t}")
        if en.count("%d") != t.count("%d"): problems.append(f"{i}: %d")
        if en.count("\n") != t.count("\n"): problems.append(f"{i}: Zeilen")
        if en.startswith(" ") != t.startswith(" ") or en.endswith(" ") != t.endswith(" "): problems.append(f"{i}: Leerzeichen am Rand {en!r} / {t!r}")
        table[en] = t
    print(lang, len(table), "OK" if not problems else problems[:15])
    ok_all &= not problems
    json.dump(table, open(f"{OUT}/{lang}.json", "w"), ensure_ascii=False, indent=0)
sys.exit(0 if ok_all else 1)
