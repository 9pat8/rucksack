package app.rucksack.nature

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Bereitet ein Foto für das Erkennungsmodell vor: quadratischer Ausschnitt aus der Bildmitte,
 * auf 224 × 224 Pixel verkleinert (Mittelwert der überdeckten Fläche, damit nichts flimmert)
 * und mit den Werten aus dem CLIP-Training normalisiert. Ergebnis: [1, 3, 224, 224] (NCHW).
 */
object Preprocess {
    const val SIZE = 224
    private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    private class Taps(val start: IntArray, val weights: Array<FloatArray>)

    private fun taps(src: Int, dst: Int): Taps {
        val s = src.toDouble() / dst
        val start = IntArray(dst)
        val weights = arrayOfNulls<FloatArray>(dst)
        for (i in 0 until dst) {
            if (s >= 1.0) {
                val a = i * s
                val b = (i + 1) * s
                val j0 = floor(a).toInt()
                val j1 = min(src, ceil(b).toInt())
                val w = DoubleArray(j1 - j0) { k ->
                    val j = j0 + k
                    max(0.0, min(j + 1.0, b) - max(j.toDouble(), a))
                }
                val tot = w.sum()
                start[i] = j0
                weights[i] = FloatArray(w.size) { (w[it] / tot).toFloat() }
            } else {
                // Vergrössern (nur bei sehr kleinen Bildern): bilinear
                val c = (i + 0.5) * s - 0.5
                val j0 = floor(c).toInt()
                val t = (c - j0).toFloat()
                val lo = (j0).coerceIn(0, src - 1)
                val hi = (j0 + 1).coerceIn(0, src - 1)
                start[i] = lo
                weights[i] = if (lo == hi) floatArrayOf(1f) else floatArrayOf(1f - t, t)
            }
        }
        @Suppress("UNCHECKED_CAST")
        return Taps(start, weights as Array<FloatArray>)
    }

    /** [argb]: Pixel wie bei Bitmap.getPixels (0xAARRGGBB), Zeile für Zeile. */
    fun toTensor(argb: IntArray, width: Int, height: Int): FloatArray {
        require(argb.size >= width * height && width > 0 && height > 0)
        val side = min(width, height)
        val x0 = (width - side) / 2
        val y0 = (height - side) / 2
        val t = taps(side, SIZE)

        // 1. waagrecht: jede Zeile des Ausschnitts auf SIZE Spalten bringen
        val tmp = FloatArray(side * SIZE * 3)
        for (y in 0 until side) {
            val row = (y0 + y) * width + x0
            for (i in 0 until SIZE) {
                val j0 = t.start[i]
                val w = t.weights[i]
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in w.indices) {
                    val p = argb[row + j0 + k]
                    val wk = w[k]
                    r += wk * ((p shr 16) and 0xFF)
                    g += wk * ((p shr 8) and 0xFF)
                    b += wk * (p and 0xFF)
                }
                val o = (y * SIZE + i) * 3
                tmp[o] = r
                tmp[o + 1] = g
                tmp[o + 2] = b
            }
        }

        // 2. senkrecht und normalisieren
        val plane = SIZE * SIZE
        val out = FloatArray(3 * plane)
        for (i in 0 until SIZE) {
            val j0 = t.start[i]
            val w = t.weights[i]
            for (x in 0 until SIZE) {
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in w.indices) {
                    val o = ((j0 + k) * SIZE + x) * 3
                    val wk = w[k]
                    r += wk * tmp[o]
                    g += wk * tmp[o + 1]
                    b += wk * tmp[o + 2]
                }
                val idx = i * SIZE + x
                out[idx] = (r / 255f - MEAN[0]) / STD[0]
                out[plane + idx] = (g / 255f - MEAN[1]) / STD[1]
                out[2 * plane + idx] = (b / 255f - MEAN[2]) / STD[2]
            }
        }
        return out
    }
}
