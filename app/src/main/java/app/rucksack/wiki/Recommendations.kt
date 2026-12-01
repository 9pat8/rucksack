package app.rucksack.wiki

import app.rucksack.core.Lang
import app.rucksack.core.Language
import app.rucksack.core.tr
import app.rucksack.core.tx

/**
 * Handverlesene Nachschlagewerke aus dem Kiwix-Katalog, nach Thema geordnet.
 * Die Dateien werden zur Laufzeit über ihren Namen im Katalog gesucht, damit immer
 * die neueste Ausgabe geladen wird.
 */
data class Recommended(
    val name: String,                 // Name im Kiwix-Katalog
    val flavours: List<String>,       // bevorzugte Varianten, die erste vorhandene wird genommen
    val title: String,
    val description: String,
    val english: Boolean = false,
)

data class RecommendedGroup(val title: String, val items: List<Recommended>)

object Recommendations {
    /** Empfehlungen in der gewählten App-Sprache */
    val groups: List<RecommendedGroup>
        get() = when (Lang.current) {
            Language.DE -> germanGroups()
            Language.EN -> englishGroups()
            // Englische Werke als «English» kennzeichnen
            else -> listOf(ownLanguageGroup(Lang.current)) +
                englishGroups().map { g -> g.copy(items = g.items.map { it.copy(english = true) }) }
        }

    /** Werke in der gewählten Sprache (weitere Sprachen), vor der englischen Liste */
    private fun ownLanguageGroup(l: Language): RecommendedGroup {
        val c = l.code
        val items = mutableListOf<Recommended>()
        items += Recommended("wikipedia_${c}_all", listOf("mini", "nopic"), "Wikipedia ${l.nativeName} – " + tx("short version"),
            tx("The introduction of every article. Ideal as a source for the AI."))
        items += Recommended("wikipedia_${c}_all", listOf("nopic"), "Wikipedia ${l.nativeName} – " + tx("without images"),
            tx("All articles in full, but without images."))
        items += Recommended("wikipedia_${c}_medicine", listOf("nopic", "maxi"), "WikiMed ${l.nativeName}",
            tx("Diseases, injuries, medicines and anatomy from Wikipedia."))
        if (l != Language.AR) items += Recommended("wikivoyage_${c}_all", listOf("nopic", "maxi"), "Wikivoyage ${l.nativeName}",
            tx("The free travel guide for countries and cities worldwide."))
        items += Recommended("wiktionary_${c}_all", listOf("nopic", ""), "Wiktionary ${l.nativeName}",
            tx("Dictionary with meanings, grammar and translations."))
        return RecommendedGroup(l.nativeName, items)
    }

    // Englische Werke, die es nur auf Englisch gibt – in beiden Listen
    private fun medicineEn() = listOf(
        Recommended("irp.fas.org_en_military-medicine", listOf(""), "Military Medicine",
            tr("Medizinische Handbücher des US-Militärs, u.a. Versorgung unter schwierigen Bedingungen.",
                "Medical handbooks of the US military, including care under difficult conditions."), english = true),
        Recommended("nhs.uk_en_medicines", listOf(""), "NHS Medicines A–Z",
            tr("Gängige Medikamente: wofür, wie einnehmen, Nebenwirkungen (britischer Gesundheitsdienst).",
                "Common medicines: what for, how to take them, side effects (UK National Health Service)."), english = true),
        Recommended("zimgit-medicine_en", listOf(""), "Medical Library",
            tr("Sammlung medizinischer Handbücher für die Selbsthilfe.", "Collection of medical handbooks for self-help."), english = true),
    )

    private fun emergencyEn() = listOf(
        Recommended("zimgit-water_en", listOf(""), "Water Treatment Library",
            tr("Wasser finden, aufbereiten und trinkbar machen.", "Finding water, treating it and making it drinkable."), english = true),
        Recommended("zimgit-post-disaster_en", listOf(""), "Post Disaster Resource Library",
            tr("Leben nach einer Katastrophe: Unterkunft, Hygiene, Versorgung.", "Life after a disaster: shelter, hygiene, supplies."), english = true),
        Recommended("zimgit-food-preparation_en", listOf(""), "Food for Preppers",
            tr("Lebensmittel lagern, haltbar machen und zubereiten.", "Storing, preserving and preparing food."), english = true),
        Recommended("usda-2015_en", listOf(""), "USDA Guide to Home Canning",
            tr("Einmachen und Einkochen, Schritt für Schritt (US-Landwirtschaftsministerium).",
                "Home canning, step by step (US Department of Agriculture)."), english = true),
        Recommended("zimgit-knots_en", listOf(""), "A Library of Knots",
            tr("Knoten für Seil, Zelt, Boot und Klettern.", "Knots for rope, tent, boat and climbing."), english = true),
        Recommended("energypedia_en_all", listOf("nopic", "maxi"), "energypedia",
            tr("Strom und Energie abseits des Netzes: Solar, Biogas, Kochherde.", "Off-grid power and energy: solar, biogas, cookstoves."),
            english = true),
    )

    private fun recipesEn() = Recommended("publicdomainrecipes.com_en_all", listOf(""), "Public Domain Recipes",
        tr("Frei verfügbare Kochrezepte.", "Freely available recipes."), english = true)

    private fun germanGroups() = listOf(
        RecommendedGroup(
            "Grundwissen",
            listOf(
                Recommended("wikipedia_de_all", listOf("mini"), "Wikipedia Deutsch – Kurzfassung",
                    "Die Einleitung jedes Artikels der deutschen Wikipedia. Ideal als Quelle für die KI."),
                Recommended("wikipedia_de_all", listOf("nopic"), "Wikipedia Deutsch – ohne Bilder",
                    "Alle Artikel vollständig, aber ohne Bilder."),
                Recommended("wikipedia_de_top", listOf("mini", "nopic"), "Das Beste von Wikipedia",
                    "Eine Auswahl der wichtigsten Artikel. Klein, wenn wenig Speicher frei ist."),
                Recommended("klexikon_de_all", listOf("nopic", "maxi"), "Klexikon",
                    "Das Kinderlexikon: Wissen einfach erklärt."),
            ),
        ),
        RecommendedGroup(
            "Gesundheit & Erste Hilfe",
            listOf(
                Recommended("wikipedia_de_medicine", listOf("nopic", "maxi"), "WikiMed – Medizin",
                    "Krankheiten, Verletzungen, Medikamente und Anatomie aus der deutschen Wikipedia."),
            ) + medicineEn(),
        ),
        RecommendedGroup("Notfall & Selbstversorgung", emergencyEn()),
        RecommendedGroup(
            "Reparieren & Kochen",
            listOf(
                Recommended("ifixit_de_all", listOf(""), "iFixit Deutsch",
                    "Reparaturanleitungen mit Bildern für Handys, Geräte, Autos und Haushalt."),
                recipesEn(),
            ),
        ),
        RecommendedGroup(
            "Reisen & Sprache",
            listOf(
                Recommended("wikivoyage_de_all", listOf("nopic", "maxi"), "Wikivoyage Deutsch",
                    "Der freie Reiseführer für Länder und Städte weltweit."),
                Recommended("wiktionary_de_all", listOf("nopic", "maxi"), "Wiktionary Deutsch",
                    "Wörterbuch mit Bedeutungen, Grammatik und Übersetzungen."),
            ),
        ),
        RecommendedGroup(
            "Lernen & Lesen",
            listOf(
                Recommended("wikibooks_de_all", listOf("nopic", "maxi"), "Wikibooks Deutsch",
                    "Freie Lehrbücher, von Mathematik bis Kochen."),
                Recommended("wikiversity_de_all", listOf("nopic", "maxi"), "Wikiversity Deutsch",
                    "Kurse und Lernmaterial zu vielen Themen."),
                Recommended("gutenberg_de_all", listOf(""), "Projekt Gutenberg Deutsch",
                    "Tausende klassische Bücher, deren Urheberrecht abgelaufen ist."),
            ),
        ),
    )

    private fun englishGroups() = listOf(
        RecommendedGroup(
            tx("Basics"),
            listOf(
                Recommended("wikipedia_en_all", listOf("mini"), "Wikipedia English – short version",
                    tx("The introduction of every article of the English Wikipedia. Ideal as a source for the AI.")),
                Recommended("wikipedia_en_all", listOf("nopic"), "Wikipedia English – without images",
                    tx("All articles in full, but without images.")),
                Recommended("wikipedia_en_top", listOf("mini", "nopic"), "The best of Wikipedia",
                    tx("A selection of the most important articles. Small, if little storage is free.")),
                Recommended("wikipedia_en-simple_all", listOf("nopic", "mini"), "Simple English Wikipedia",
                    tx("Articles in simple English: easy to read and much smaller.")),
            ),
        ),
        RecommendedGroup(
            tx("Health & first aid"),
            listOf(
                Recommended("wikipedia_en_medicine", listOf("nopic", "maxi"), "WikiMed – Medicine",
                    tx("Diseases, injuries, medicines and anatomy from the English Wikipedia.")),
            ) + medicineEn(),
        ),
        RecommendedGroup(tx("Emergency & self-sufficiency"), emergencyEn()),
        RecommendedGroup(
            tx("Repair & cooking"),
            listOf(
                Recommended("ifixit_en_all", listOf(""), "iFixit English",
                    tx("Repair guides with pictures for phones, devices, cars and household.")),
                recipesEn(),
            ),
        ),
        RecommendedGroup(
            tx("Travel & language"),
            listOf(
                Recommended("wikivoyage_en_all", listOf("nopic", "maxi"), "Wikivoyage English",
                    tx("The free travel guide for countries and cities worldwide.")),
                Recommended("wiktionary_en_all", listOf("nopic", "maxi"), "Wiktionary English",
                    tx("Dictionary with meanings, grammar and translations.")),
            ),
        ),
        RecommendedGroup(
            tx("Learning"),
            listOf(
                Recommended("wikibooks_en_all", listOf("nopic", "maxi"), "Wikibooks English",
                    tx("Free textbooks, from mathematics to cooking.")),
                Recommended("wikiversity_en_all", listOf("nopic", "maxi"), "Wikiversity English",
                    tx("Courses and learning material on many topics.")),
            ),
        ),
    )

    /** "wikipedia_de_all_mini_2026-10.zim" -> "wikipedia_de_all_mini" (ohne Datum) */
    fun baseOf(fileName: String): String =
        fileName.removeSuffix(".zim").replace(Regex("_\\d{4}-\\d{2}[a-z]?$"), "")
}
