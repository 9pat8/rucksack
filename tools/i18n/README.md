# Übersetzungen

Die Texte stehen als `tr("Deutsch", "English")` bzw. `tx("English")` im Code. Für die weiteren Sprachen
gibt es pro Sprache eine Tabelle `app/src/main/assets/i18n/<code>.json` (Schlüssel = englischer Text,
eingesetzte Werte als `{0}`, `{1}` …).

- `extract.py` sucht alle `tr`/`tx`-Aufrufe und schreibt `strings.json` (mit `extras.py`: Aufzählungen,
  Kontinente, Modellbeschreibungen, Warnhinweise der Artenliste).
- `en_list.txt`: dieselben Texte nummeriert, als Vorlage zum Übersetzen.
- `tr/<code>.txt`: Übersetzung, eine Zeile pro Text im Format `Nummer|Text` (`\n` für Zeilenumbrüche).
- `python3 assemble.py es fr …` prüft Platzhalter, `%d`, Zeilen und Vollständigkeit und schreibt die JSON-Tabellen.

Neue Texte: hinten in `strings.json`/`en_list.txt` anhängen (Nummern nicht verschieben) und in jeder
`tr/<code>.txt` ergänzen. Fehlt eine Übersetzung, zeigt die App den englischen Text.
Die Übersetzungen hat Claude (KI) geschrieben; Korrekturen von Muttersprachlern sind willkommen.
