package app.rucksack.nature

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class NatureTest {
    private fun synthetic(w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val r = (x * 7 + y * 3) % 256
        val g = (x * x / 13 + y * 5) % 256
        val b = ((x / 10) * (y / 10) * 11) % 256
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun at(t: FloatArray, c: Int, y: Int, x: Int) = t[c * 224 * 224 + y * 224 + x]

    /** Werte aus der Python-Referenz (prep_ref.py) */
    @Test
    fun preprocessMatchesReference() {
        val pts = listOf(Triple(0, 0, 0), Triple(1, 10, 20), Triple(2, 100, 50), Triple(0, 223, 223),
            Triple(1, 112, 0), Triple(2, 5, 200), Triple(0, 77, 133), Triple(1, 200, 17))
        val down = floatArrayOf(0.98922f, -1.35349f, 1.9326f, -0.28181f, 1.66423f, -1.48022f, 1.28022f, 1.21084f)
        val up = floatArrayOf(0.76246f, -0.14332f, 1.02251f, 0.26612f, -1.14254f, -1.48022f, 0.8206f, -1.56289f)
        val t1 = Preprocess.toTensor(synthetic(500, 300), 500, 300)
        val t2 = Preprocess.toTensor(synthetic(150, 100), 150, 100)
        pts.forEachIndexed { i, (c, y, x) ->
            assertEquals("down $i", down[i], at(t1, c, y, x), 2e-4f)
            assertEquals("up $i", up[i], at(t2, c, y, x), 2e-4f)
        }
    }

    private fun table(): SpeciesTable {
        val dir = File("src/main/assets/nature")
        return File(dir, "species.emb").inputStream().buffered().use { emb ->
            File(dir, "species.tsv").bufferedReader().use { SpeciesTable.read(emb, it) }
        }
    }

    @Test
    fun speciesTableLoads() {
        val t = table()
        assertTrue(t.size > 40_000)
        assertEquals(768, t.dim)
        val b = t.byName("Allium ursinum")!!
        assertEquals("Bärlauch", b.german)
        assertEquals("Pflanze", b.group)
        assertTrue(t.byName("Colchicum autumnale")!!.danger.contains("giftig"))
        assertTrue(t.byName("Amanita phalloides")!!.danger.contains("tödlich"))
        // Schweizer Schreibweise
        assertTrue(t.species.none { it.german.contains('ß') })
    }

    /** JPEG lesen mit javax.imageio (per Reflection, weil die Android-Klassenliste es nicht kennt). */
    private fun argb(f: File): Triple<IntArray, Int, Int> {
        val img = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java).invoke(null, f)!!
        val c = img.javaClass
        val w = c.getMethod("getWidth").invoke(img) as Int
        val h = c.getMethod("getHeight").invoke(img) as Int
        val px = IntArray(w * h)
        val t = Int::class.javaPrimitiveType!!
        c.getMethod("getRGB", t, t, t, t, IntArray::class.java, t, t).invoke(img, 0, 0, w, h, px, 0, w)
        return Triple(px, w, h)
    }

    /** Ganze Kette wie auf dem Handy: Bild → Vorverarbeitung → ONNX-Modell → Artenliste. */
    @Test
    fun identifiesTestPhotos() {
        val model = System.getenv("NATURE_MODEL")
        assumeTrue("NATURE_MODEL nicht gesetzt", model != null && File(model).exists())
        val t = table()
        Encoder(model!!, 2).use { enc ->
            fun top(f: File): Ranking {
                val (px, w, h) = argb(f)
                return t.rank(enc.embed(Preprocess.toTensor(px, w, h)))
            }
            for (name in listOf("baerlauch_896.jpg", "Allium_ursinum_003.JPG")) {
                val r = top(File("/home/claude/testdata/img/$name"))
                println("$name -> ${r.top?.species?.scientific} ${r.top?.probability}")
                assertEquals("Allium ursinum", r.top?.species?.scientific)
                assertTrue(!r.unclear)
            }

            // Fotos von iNaturalist aus dem Jahr 2026 (nach dem Training des Modells aufgenommen)
            val dir = System.getenv("NATURE_IMAGES") ?: return
            val meta = JSONArray(File(dir, "meta.json").readText())
            // Wie auf dem Handy: Arten aus dem Land des Fotos bevorzugen
            val regions = app.rucksack.maps.Regions.parse(File("src/main/assets/maps/regions.json").readText())
            val range = SpeciesRange.read(File("src/main/assets/nature/range.bin").readBytes(), t.size)
            var top1 = 0
            var top5 = 0
            for (i in 0 until meta.length()) {
                val m = meta.getJSONObject(i)
                val truth = m.getString("truth")
                val f = File(dir, File(m.getString("file")).name)
                val region = if (m.has("lat")) regions.firstOrNull { it.area.contains(m.getDouble("lon"), m.getDouble("lat")) } else null
                val bonus = region?.let { range.bonus(it, regions, t.size) }
                val (px, w, h) = argb(f)
                val r = t.rank(enc.embed(Preprocess.toTensor(px, w, h)), bonus = bonus)
                val names = r.hits.map { it.species.scientific }
                if (names.first() == truth) top1++
                if (truth in names) top5++
            }
            println("iNaturalist 2026: top1 $top1/${meta.length()}, top5 $top5/${meta.length()}")
            assertTrue(top1 >= meta.length() * 0.8)

            // Kein Lebewesen: einfarbiges Bild muss als unklar gelten
            val grey = IntArray(400 * 400) { 0xFF808080.toInt() }
            val rg = t.rank(enc.embed(Preprocess.toTensor(grey, 400, 400)))
            println("grau -> ${rg.top?.species?.scientific} ${rg.top?.probability}")
            assertTrue(rg.unclear)
        }
    }
}
