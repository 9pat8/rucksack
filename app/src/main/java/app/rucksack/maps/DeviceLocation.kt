package app.rucksack.maps

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.location.LocationManagerCompat

/**
 * Standort direkt vom Handy (GPS und, falls eingeschaltet, Standortdienst des Handys).
 * Früher lieferte die Standort-Engine von MapLibre auf manchen Handys nichts – ohne Fehlermeldung.
 * Hier holen wir den Standort selbst und geben ihn an die Karte weiter.
 * Die App sendet den Standort nirgends hin.
 */
class DeviceLocation(ctx: Context) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listener: LocationListener? = null

    fun isEnabled(): Boolean = try {
        LocationManagerCompat.isLocationEnabled(lm)
    } catch (e: Exception) {
        true
    }

    private fun providers(): List<String> {
        val all = try { lm.getProviders(true) } catch (e: Exception) { emptyList() }
        val wanted = mutableListOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) wanted += LocationManager.FUSED_PROVIDER
        return wanted.filter { it in all }
    }

    /** Neuester bekannter Standort (kann Minuten alt sein), oder null. */
    @SuppressLint("MissingPermission")
    fun lastKnown(): Location? {
        val list = (providers() + LocationManager.PASSIVE_PROVIDER).mapNotNull { p ->
            try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
        }
        return list.maxByOrNull { it.time }
    }

    /** Laufende Updates; [onLocation] wird im Haupt-Thread aufgerufen. Nur bessere oder neuere Werte. */
    @SuppressLint("MissingPermission")
    fun start(onLocation: (Location) -> Unit) {
        stop()
        var best: Location? = null
        val l = LocationListener { loc ->
            val b = best
            // Ungenauere Netzwerk-Werte nicht über einen frischen GPS-Wert legen
            val take = b == null || loc.time - b.time > 10_000 || loc.accuracy <= b.accuracy + 5
            if (take) {
                best = loc
                onLocation(loc)
            }
        }
        listener = l
        for (p in providers()) {
            try {
                lm.requestLocationUpdates(p, 2000L, 0f, l, Looper.getMainLooper())
            } catch (e: Exception) {
                Log.w("DeviceLocation", "Anbieter $p", e)
            }
        }
    }

    fun stop() {
        listener?.let { try { lm.removeUpdates(it) } catch (_: Exception) {} }
        listener = null
    }

    val running: Boolean get() = listener != null
}
