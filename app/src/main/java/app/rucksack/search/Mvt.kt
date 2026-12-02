package app.rucksack.search

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh

/**
 * Kleiner Leser für Vektorkacheln (Mapbox Vector Tile, Protobuf). Liest nur die gewünschten Ebenen und
 * entschlüsselt Geometrien erst auf Verlangen.
 */
class MvtLayer(val name: String, val extent: Int, val keys: Array<String>, val values: Array<Any?>, val features: List<MvtFeature>)

class MvtFeature(val type: Int, private val tags: IntArray, private val geometry: IntArray) {
    fun props(layer: MvtLayer): Map<String, Any?> {
        val m = HashMap<String, Any?>(tags.size)
        var i = 0
        while (i + 1 < tags.size) {
            val k = tags[i]
            val v = tags[i + 1]
            if (k < layer.keys.size && v < layer.values.size) m[layer.keys[k]] = layer.values[v]
            i += 2
        }
        return m
    }

    /** Wert eines Schlüssels, ohne alle Eigenschaften zu entpacken */
    fun prop(layer: MvtLayer, key: String): Any? {
        var i = 0
        while (i + 1 < tags.size) {
            if (tags[i] < layer.keys.size && layer.keys[tags[i]] == key) return layer.values.getOrNull(tags[i + 1])
            i += 2
        }
        return null
    }

    /** Linienzüge bzw. Punkte in Kachelkoordinaten: Liste von [x0, y0, x1, y1, …] */
    fun paths(): List<IntArray> {
        val out = ArrayList<IntArray>()
        var cur = IntArrayBuilder()
        var x = 0
        var y = 0
        var i = 0
        while (i < geometry.size) {
            val cmd = geometry[i] and 7
            val count = geometry[i] ushr 3
            i++
            when (cmd) {
                1 -> { // MoveTo
                    repeat(count) {
                        if (i + 1 >= geometry.size) return out
                        x += zigzag(geometry[i]); y += zigzag(geometry[i + 1]); i += 2
                        if (cur.size > 0) out += cur.toArray()
                        cur = IntArrayBuilder()
                        cur.add(x); cur.add(y)
                    }
                }
                2 -> { // LineTo
                    repeat(count) {
                        if (i + 1 >= geometry.size) return out
                        x += zigzag(geometry[i]); y += zigzag(geometry[i + 1]); i += 2
                        cur.add(x); cur.add(y)
                    }
                }
                7 -> Unit // ClosePath
                else -> return out
            }
        }
        if (cur.size > 0) out += cur.toArray()
        return out
    }

    companion object {
        const val POINT = 1
        const val LINE = 2
        const val POLYGON = 3
        private fun zigzag(n: Int) = (n ushr 1) xor -(n and 1)
    }
}

private class IntArrayBuilder {
    private var a = IntArray(16)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    fun toArray(): IntArray = a.copyOf(size)
}

object Mvt {
    fun decode(data: ByteArray, wanted: Set<String>): Map<String, MvtLayer> {
        val out = HashMap<String, MvtLayer>()
        val r = Pb(data, 0, data.size)
        while (r.more()) {
            val tag = r.varint().toInt()
            if (tag ushr 3 == 3 && tag and 7 == 2) {
                val len = r.varint().toInt()
                val sub = Pb(data, r.pos, r.pos + len)
                r.pos += len
                layer(sub, wanted)?.let { out[it.name] = it }
            } else r.skip(tag and 7)
        }
        return out
    }

    private fun layer(r: Pb, wanted: Set<String>): MvtLayer? {
        // Name zuerst suchen, damit unerwünschte Ebenen nicht entschlüsselt werden
        var name: String? = null
        val start = r.pos
        while (r.more()) {
            val tag = r.varint().toInt()
            if (tag ushr 3 == 1 && tag and 7 == 2) {
                name = r.string()
                break
            } else r.skip(tag and 7)
        }
        if (name == null || name !in wanted) return null
        r.pos = start
        val keys = ArrayList<String>()
        val values = ArrayList<Any?>()
        val features = ArrayList<MvtFeature>()
        var extent = 4096
        while (r.more()) {
            val tag = r.varint().toInt()
            when (tag ushr 3) {
                2 -> {
                    val len = r.varint().toInt()
                    features += feature(Pb(r.buf, r.pos, r.pos + len))
                    r.pos += len
                }
                3 -> keys += r.string()
                4 -> {
                    val len = r.varint().toInt()
                    values += value(Pb(r.buf, r.pos, r.pos + len))
                    r.pos += len
                }
                5 -> extent = r.varint().toInt()
                else -> r.skip(tag and 7)
            }
        }
        return MvtLayer(name, extent, keys.toTypedArray(), values.toTypedArray(), features)
    }

    private fun feature(r: Pb): MvtFeature {
        var type = 0
        var tags = IntArray(0)
        var geom = IntArray(0)
        while (r.more()) {
            val tag = r.varint().toInt()
            when (tag ushr 3) {
                2 -> tags = r.packed()
                3 -> type = r.varint().toInt()
                4 -> geom = r.packed()
                else -> r.skip(tag and 7)
            }
        }
        return MvtFeature(type, tags, geom)
    }

    private fun value(r: Pb): Any? {
        var v: Any? = null
        while (r.more()) {
            val tag = r.varint().toInt()
            v = when (tag ushr 3) {
                1 -> r.string()
                2 -> java.lang.Float.intBitsToFloat(r.fixed32())
                3 -> java.lang.Double.longBitsToDouble(r.fixed64())
                4, 5 -> r.varint()
                6 -> r.varint().let { (it ushr 1) xor -(it and 1) }
                7 -> r.varint() != 0L
                else -> { r.skip(tag and 7); v }
            }
        }
        return v
    }

    /** Kachelkoordinaten → Länge/Breite */
    fun lon(z: Int, x: Long, px: Int, extent: Int): Double = (x + px.toDouble() / extent) / (1L shl z) * 360.0 - 180.0

    fun lat(z: Int, y: Long, py: Int, extent: Int): Double {
        val n = PI * (1 - 2 * (y + py.toDouble() / extent) / (1L shl z))
        return Math.toDegrees(atan(sinh(n)))
    }
}

/** Minimaler Protobuf-Leser */
internal class Pb(val buf: ByteArray, var pos: Int, private val end: Int) {
    fun more() = pos < end

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (pos < end) {
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        return result
    }

    fun fixed32(): Int {
        var v = 0
        for (i in 0 until 4) v = v or ((buf[pos + i].toInt() and 0xff) shl (8 * i))
        pos += 4
        return v
    }

    fun fixed64(): Long {
        var v = 0L
        for (i in 0 until 8) v = v or ((buf[pos + i].toLong() and 0xff) shl (8 * i))
        pos += 8
        return v
    }

    fun string(): String {
        val len = varint().toInt()
        val s = String(buf, pos, len, Charsets.UTF_8)
        pos += len
        return s
    }

    fun packed(): IntArray {
        val len = varint().toInt()
        val stop = pos + len
        var a = IntArray(16)
        var n = 0
        while (pos < stop) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = varint().toInt()
        }
        pos = stop
        return a.copyOf(n)
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> pos += 8
            2 -> {
                // erst die Länge lesen, dann weiterspringen (pos += varint() würde die alte Position verwenden)
                val n = varint().toInt()
                pos += n
            }
            5 -> pos += 4
            else -> pos = end
        }
    }
}
