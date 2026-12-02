package app.rucksack.ui

import android.graphics.Bitmap
import android.util.DisplayMetrics
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import app.rucksack.core.tr
import app.rucksack.maps.RegionDef
import app.rucksack.places.Place
import app.rucksack.places.PlaceKind
import app.rucksack.places.PlaceSet
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point

/** Eigene Ebenen auf der Karte: Notfall-Orte und die Verbreitung einer Art. */
object MapLayers {
    private const val PLACES = "rk-places"
    private const val PIN = "rk-pin"
    private const val RANGE = "rk-range"
    private const val RANGE_FILL = "rk-range-fill"
    private const val RANGE_LINE = "rk-range-line"

    fun layerId(k: PlaceKind) = "rk-place-${k.code}"
    private fun iconId(k: PlaceKind) = "rk-icon-${k.code}"
    val placeLayerIds: Array<String> get() = PlaceKind.entries.map { layerId(it) }.toTypedArray()

    /** Symbol für eine Art von Ort: farbiger Kreis mit Zeichen. */
    /**
     * Symbol für die Karte. MapLibre rechnet die Grösse aus der Pixeldichte der Bitmap um; ohne feste Dichte
     * nimmt Android die des Bildschirms (beim S21 Ultra 3.5) und die Symbole werden winzig. Darum 120 px bei
     * Dichte 3 = 40 dp bei Symbolgrösse 1.
     */
    fun mapIcon(k: PlaceKind): Bitmap = icon(k, 120).also { it.density = DisplayMetrics.DENSITY_DEFAULT * 3 }

    fun icon(k: PlaceKind, size: Int = 72): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // dunkler Rand, damit das Symbol auch auf hellen Flächen auffällt
        p.color = 0x66000000
        c.drawCircle(r, r, r, p)
        p.color = Color.WHITE
        c.drawCircle(r, r, r * 0.93f, p)
        p.color = k.color
        c.drawCircle(r, r, r * 0.80f, p)
        p.color = Color.WHITE
        when (k) {
            PlaceKind.PHARMACY -> {
                // Kreuz
                val w = size * 0.13f
                val l = size * 0.27f
                c.drawRect(r - w, r - l, r + w, r + l, p)
                c.drawRect(r - l, r - w, r + l, r + w, p)
            }
            PlaceKind.SHELTER -> {
                // Internationales Zeichen des Zivilschutzes: blaues Dreieck auf Orange
                p.color = 0xFF1A3D8F.toInt()
                val path = Path()
                val h = size * 0.30f
                path.moveTo(r, r - h)
                path.lineTo(r + h * 1.05f, r + h * 0.75f)
                path.lineTo(r - h * 1.05f, r + h * 0.75f)
                path.close()
                c.drawPath(path, p)
            }
            PlaceKind.AED -> {
                // Herz mit Blitz (wie das AED-Schild)
                val path = Path()
                val h = size * 0.30f
                path.moveTo(r, r + h)
                path.cubicTo(r - h * 1.9f, r - h * 0.2f, r - h * 0.75f, r - h * 1.45f, r, r - h * 0.55f)
                path.cubicTo(r + h * 0.75f, r - h * 1.45f, r + h * 1.9f, r - h * 0.2f, r, r + h)
                path.close()
                c.drawPath(path, p)
                p.color = k.color
                val bolt = Path()
                bolt.moveTo(r + h * 0.15f, r - h * 0.75f)
                bolt.lineTo(r - h * 0.35f, r + h * 0.05f)
                bolt.lineTo(r + h * 0.02f, r + h * 0.05f)
                bolt.lineTo(r - h * 0.2f, r + h * 0.7f)
                bolt.lineTo(r + h * 0.38f, r - h * 0.15f)
                bolt.lineTo(r + h * 0.02f, r - h * 0.15f)
                bolt.close()
                c.drawPath(bolt, p)
            }
            PlaceKind.RESCUE -> {
                // Sechsarmiger Stern wie beim Rettungsdienst
                val w = size * 0.085f
                val l = size * 0.29f
                for (a in 0 until 3) {
                    c.save()
                    c.rotate(a * 60f, r, r)
                    c.drawRect(r - w, r - l, r + w, r + l, p)
                    c.restore()
                }
            }
            else -> {
                val letter = when (k) {
                    PlaceKind.HOSPITAL -> "H"
                    PlaceKind.CHEMIST -> tr("D", "C")
                    PlaceKind.HELP -> "!"
                    PlaceKind.BUNKER -> "B"
                    PlaceKind.DOCTOR -> "Dr"
                    else -> "?"
                }
                p.textSize = size * (if (letter.length > 1) 0.4f else 0.5f)
                p.typeface = Typeface.DEFAULT_BOLD
                p.textAlign = Paint.Align.CENTER
                val y = r - (p.descent() + p.ascent()) / 2
                c.drawText(letter, r, y, p)
            }
        }
        return bmp
    }

    fun placeKey(setId: String, index: Int) = "$setId:$index"

    fun findPlace(sets: List<PlaceSet>, key: String): Place? {
        val id = key.substringBefore(':')
        val i = key.substringAfter(':').toIntOrNull() ?: return null
        return sets.firstOrNull { it.id == id }?.places?.getOrNull(i)
    }

    /**
     * Orte einzeichnen bzw. aktualisieren. Nach jedem neuen Kartenstil nochmals aufrufen.
     * Die Orte kommen als GeoJSON vom lokalen Kartenserver; MapLibre liest sie selbst ein
     * (auch Hunderttausende Punkte, ohne den Speicher der App zu belasten).
     */
    fun showPlaces(style: Style, url: String, visible: Set<PlaceKind>, dark: Boolean) {
        val src = style.getSourceAs<GeoJsonSource>(PLACES)
        if (src == null) {
            style.addSource(GeoJsonSource(PLACES, java.net.URI(url)))
            for (k in PlaceKind.entries) style.addImage(iconId(k), mapIcon(k))
            // Wichtige Orte zuletzt, damit sie oben liegen
            for (k in PlaceKind.entries.reversed()) {
                val layer = SymbolLayer(layerId(k), PLACES)
                    .withFilter(eq(get("k"), literal(k.code)))
                    .withProperties(
                        PropertyFactory.iconImage(iconId(k)),
                        // etwa 18 dp weit weg bis 34 dp ganz nah
                        PropertyFactory.iconSize(interpolate(linear(), zoom(), stop(5, 0.45f), stop(10, 0.55f), stop(13, 0.65f), stop(15, 0.75f), stop(17, 0.85f))),
                        // Weit weg verdecken sich nahe Orte gegenseitig; ab Zoom 12 werden alle gezeigt
                        PropertyFactory.iconAllowOverlap(step(zoom(), literal(false), stop(12, literal(true)))),
                        PropertyFactory.iconIgnorePlacement(step(zoom(), literal(false), stop(15, literal(true)))),
                        PropertyFactory.textField(step(zoom(), literal(""), stop(13, get("n")))),
                        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                        PropertyFactory.textSize(11f),
                        PropertyFactory.textOffset(arrayOf(0f, 1.6f)),
                        PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                        PropertyFactory.textOptional(true),
                        PropertyFactory.textColor(if (dark) "#E6E2D9" else "#2B2A26"),
                        PropertyFactory.textHaloColor(if (dark) "#151513" else "#FFFFFF"),
                        PropertyFactory.textHaloWidth(1.4f),
                    )
                layer.minZoom = k.minZoom
                style.addLayer(layer)
            }
        } else {
            src.setUri(url)
        }
        setVisible(style, visible)
    }

    fun setVisible(style: Style, visible: Set<PlaceKind>) {
        for (k in PlaceKind.entries) {
            style.getLayer(layerId(k))?.setProperties(
                PropertyFactory.visibility(if (k in visible) Property.VISIBLE else Property.NONE),
            )
        }
    }

    /** Stecknadel für einen Suchtreffer (zuoberst) */
    fun showPin(style: Style, lat: Double, lon: Double) {
        val feature = Feature.fromGeometry(Point.fromLngLat(lon, lat))
        val src = style.getSourceAs<GeoJsonSource>(PIN)
        if (src != null) {
            src.setGeoJson(feature)
            return
        }
        style.addImage(PIN, pinIcon())
        style.addSource(GeoJsonSource(PIN, feature))
        style.addLayer(
            SymbolLayer(PIN, PIN).withProperties(
                PropertyFactory.iconImage(PIN),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }

    fun hidePin(style: Style) {
        style.getLayer(PIN)?.let { style.removeLayer(it) }
        style.getSource(PIN)?.let { style.removeSource(it) }
    }

    /** Rote Stecknadel, 36 × 48 dp */
    private fun pinIcon(): Bitmap {
        val w = 108
        val h = 144
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.density = DisplayMetrics.DENSITY_DEFAULT * 3
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = w / 2f - 6f
        val path = android.graphics.Path().apply {
            moveTo(w / 2f, h - 4f)
            lineTo(w / 2f - r * 0.62f, r * 1.75f)
            lineTo(w / 2f + r * 0.62f, r * 1.75f)
            close()
        }
        p.color = 0x55000000
        c.drawCircle(w / 2f, r + 6f, r + 4f, p)
        p.color = 0xFFC62828.toInt()
        c.drawPath(path, p)
        c.drawCircle(w / 2f, r + 6f, r, p)
        p.color = Color.WHITE
        c.drawCircle(w / 2f, r + 6f, r * 0.38f, p)
        return bmp
    }

    /** Länder einfärben (Verbreitung einer Art). Unter den Ortsnamen, damit sie lesbar bleiben. */
    fun showRange(style: Style, regions: List<RegionDef>) {
        val features = regions.map { r ->
            val polys = r.area.polygons.map { ring ->
                val pts = (ring.indices step 2).map { Point.fromLngLat(ring[it], ring[it + 1]) }.toMutableList()
                if (pts.isNotEmpty() && pts.first() != pts.last()) pts += pts.first()
                listOf(pts)
            }
            Feature.fromGeometry(MultiPolygon.fromLngLats(polys))
        }
        val fc = FeatureCollection.fromFeatures(features)
        val src = style.getSourceAs<GeoJsonSource>(RANGE)
        if (src != null) {
            src.setGeoJson(fc)
            return
        }
        style.addSource(GeoJsonSource(RANGE, fc))
        val fill = FillLayer(RANGE_FILL, RANGE).withProperties(
            PropertyFactory.fillColor("#2E9E6A"),
            PropertyFactory.fillOpacity(interpolate(linear(), zoom(), stop(2, 0.45f), stop(8, 0.2f))),
        )
        val line = LineLayer(RANGE_LINE, RANGE).withProperties(
            PropertyFactory.lineColor("#1E7A50"),
            PropertyFactory.lineWidth(1.2f),
        )
        val firstSymbol = style.layers.firstOrNull { it is SymbolLayer && !it.id.startsWith("rk-") }?.id
        if (firstSymbol != null) {
            style.addLayerBelow(fill, firstSymbol)
            style.addLayerBelow(line, firstSymbol)
        } else {
            style.addLayer(fill)
            style.addLayer(line)
        }
    }

    fun hideRange(style: Style) {
        style.getLayer(RANGE_FILL)?.let { style.removeLayer(it) }
        style.getLayer(RANGE_LINE)?.let { style.removeLayer(it) }
        style.getSource(RANGE)?.let { style.removeSource(it) }
    }
}
