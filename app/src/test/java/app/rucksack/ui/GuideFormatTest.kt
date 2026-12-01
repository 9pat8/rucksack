package app.rucksack.ui

import app.rucksack.ai.EmergencyGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuideFormatTest {
    private fun chapters(file: String) = EmergencyGuide.parse(File("src/main/assets/notfall/$file").readText())

    @Test
    fun fireChapterIsStructured() {
        val s = GuideFormat.parse(chapters("handbuch.txt").first().text)
        assertEquals("Vorbereiten (wichtiger als die Zündmethode)", s[0].heading)
        assertEquals("Zünden, von leicht nach schwer", s[1].heading)
        val steps = s[1].lines
        assertEquals(5, steps.size)
        assertEquals("Feuerstahl oder Magnesiumstab", steps[0].label)
        assertEquals(GuideFormat.LineType.STEP, steps[0].type)
        assertTrue(steps[4].text.startsWith("Braucht"))
        assertEquals(GuideFormat.Kind.SAFETY, s.last().kind)
    }

    @Test
    fun bulletsAndWarnings() {
        val firstAid = GuideFormat.parse(chapters("handbuch.txt").first { it.title.startsWith("Erste Hilfe") }.text)
        val lines = firstAid.flatMap { it.lines }
        assertEquals("Helfen", lines.first { it.number == 3 }.label)
        assertEquals("Schock (blass, kalter Schweiss, schneller Puls)", lines.last().label)
        val water = GuideFormat.parse(chapters("handbook_en.txt").first { it.title.startsWith("Making water") }.text)
        assertEquals("Purification tablets (e.g. chlorine dioxide)", water.first { it.heading == "Without fire" }.lines.first().label)
        assertEquals(GuideFormat.Kind.DONT, water.last().kind)
        // Absatz mit «z.B.» vor dem Doppelpunkt ist keine Überschrift
        val poison = GuideFormat.parse(chapters("handbuch.txt").last().text)
        assertEquals(null, poison.first().heading)
    }

    @Test
    fun everyChapterHasContent() {
        for (file in listOf("handbuch.txt", "handbook_en.txt")) {
            for (c in chapters(file)) {
                val s = GuideFormat.parse(c.text)
                assertTrue(c.title, s.isNotEmpty() && s.all { it.lines.isNotEmpty() || it.heading != null })
                assertTrue(c.title, s.flatMap { it.lines }.all { it.text.isNotBlank() || it.label != null })
            }
        }
    }
}
