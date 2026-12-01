"""Zieht alle Texte aus tr("deutsch", "english") und tx("english") im Kotlin-Code.
Ausgabe: strings.json = [{"en": Vorlage, "de": Vorlage, "files": [...]}]; Vorlagen mit {0}, {1} … für ${…} bzw. $name."""
import json, os, re, sys

ROOT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "../../app/src/main/java")
ESC = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "\\": "\\", "$": "$", "'": "'", "b": "\b"}


class NotLiteral(Exception):
    pass


def skip_ws(s, i):
    while i < len(s):
        if s[i] in " \t\r\n":
            i += 1
        elif s.startswith("//", i):
            i = s.index("\n", i)
        elif s.startswith("/*", i):
            i = s.index("*/", i) + 2
        else:
            break
    return i


def skip_balanced(s, i, open_c, close_c):
    """s[i] == open_c; gibt Index nach der passenden Klammer zurück (Strings darin werden übersprungen)."""
    depth = 0
    while i < len(s):
        c = s[i]
        if c == '"':
            _, i = parse_string(s, i)
            continue
        if c == "'":
            i += 1
            while s[i] != "'":
                i += 2 if s[i] == "\\" else 1
            i += 1
            continue
        if c == open_c:
            depth += 1
        elif c == close_c:
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("unbalanced")


def parse_string(s, i):
    """s[i] == '"'. Gibt ([("lit", text) | ("expr", code)], Ende) zurück."""
    if s.startswith('"""', i):
        j = s.index('"""', i + 3)
        return [("lit", s[i + 3:j])], j + 3
    parts, buf = [], []
    j = i + 1
    while True:
        c = s[j]
        if c == "\\":
            n = s[j + 1]
            if n == "u":
                buf.append(chr(int(s[j + 2:j + 6], 16)))
                j += 6
            else:
                buf.append(ESC.get(n, n))
                j += 2
        elif c == '"':
            break
        elif c == "$" and s[j + 1] == "{":
            if buf:
                parts.append(("lit", "".join(buf))); buf = []
            end = skip_balanced(s, j + 1, "{", "}")
            parts.append(("expr", s[j + 2:end - 1]))
            j = end
        elif c == "$" and (s[j + 1].isalpha() or s[j + 1] == "_"):
            if buf:
                parts.append(("lit", "".join(buf))); buf = []
            m = re.match(r"[A-Za-z_][A-Za-z0-9_]*", s[j + 1:])
            parts.append(("expr", m.group(0)))
            j += 1 + len(m.group(0))
        else:
            buf.append(c)
            j += 1
    if buf:
        parts.append(("lit", "".join(buf)))
    return parts, j + 1


def parse_concat(s, i):
    """Ein Argument aus String-Literalen, verbunden mit +. Sonst NotLiteral."""
    i = skip_ws(s, i)
    if s[i] != '"':
        raise NotLiteral()
    parts, i = parse_string(s, i)
    while True:
        k = skip_ws(s, i)
        if s[k] == "+":
            k = skip_ws(s, k + 1)
            if s[k] != '"':
                raise NotLiteral()
            p2, i = parse_string(s, k)
            parts += p2
        else:
            return parts, k


def template(parts):
    out, n = [], 0
    for kind, v in parts:
        if kind == "lit":
            out.append(v.replace("{", "{{").replace("}", "}}"))
        else:
            out.append("{%d}" % n); n += 1
    return "".join(out)


def extract(src):
    found = []
    for m in re.finditer(r"(?<![A-Za-z0-9_.])(tr|tx)\(", src):
        i = m.end()
        try:
            if m.group(1) == "tr":
                de, i = parse_concat(src, i)
                if src[i] != ",":
                    continue
                en, i = parse_concat(src, i + 1)
            else:
                de = None
                en, i = parse_concat(src, i)
            found.append({"en": template(en), "de": template(de) if de else None})
        except (NotLiteral, ValueError, IndexError):
            continue
    return found


if __name__ == "__main__":
    allstr = {}
    for d, _, files in os.walk(ROOT):
        for f in files:
            if not f.endswith(".kt"):
                continue
            p = os.path.join(d, f)
            for e in extract(open(p, encoding="utf-8").read()):
                r = allstr.setdefault(e["en"], {"en": e["en"], "de": e["de"], "files": []})
                if os.path.basename(p) not in r["files"]:
                    r["files"].append(os.path.basename(p))
    out = sorted(allstr.values(), key=lambda r: r["en"])
    json.dump(out, open("strings.json", "w"), ensure_ascii=False, indent=1)
    dyn = sum(1 for r in out if "{0}" in r["en"])
    print(len(out), "Texte,", dyn, "mit Platzhaltern")
