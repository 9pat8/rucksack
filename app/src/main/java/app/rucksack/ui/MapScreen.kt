@file:OptIn(ExperimentalMaterial3Api::class)

package app.rucksack.ui

import app.rucksack.core.Lang
import app.rucksack.core.tr

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.rucksack.core.AppSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.rucksack.RucksackApp
import app.rucksack.core.formatBytes
import app.rucksack.maps.JobState
import app.rucksack.maps.RegionDef
import app.rucksack.places.Place
import app.rucksack.places.PlaceKind
import app.rucksack.MapFocus
import app.rucksack.maps.DeviceLocation
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Sichtbarer Kartenausschnitt (west, süd, ost, nord) für "Aktueller Ausschnitt". */
data class ViewBounds(val west: Double, val south: Double, val east: Double, val north: Double, val zoom: Double)

@Composable
fun MapScreen() {
    var managerOpen by rememberSaveable { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<ViewBounds?>(null) }

    if (managerOpen) {
        BackHandler(enabled = LocalTabActive.current) { managerOpen = false }
        MapManager(currentView = bounds, onClose = { managerOpen = false })
    } else {
        OfflineMapView(onOpenManager = { managerOpen = true }, onBounds = { bounds = it })
    }
}

@Composable
private fun OfflineMapView(onOpenManager: () -> Unit, onBounds: (ViewBounds) -> Unit) {
    val lib = RucksackApp.instance.mapLibrary
    val ctx = LocalContext.current
    val files by lib.files.collectAsState()
    val jobs by lib.jobs.collectAsState()
    val version by lib.version.collectAsState()
    val dark = AppSettings.isDark()

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val mapView = rememberMapViewWithLifecycle()

    // Notfall-Orte und Verbreitung
    val app = RucksackApp.instance
    val placeSets by app.places.sets.collectAsState()
    val visibleKinds by app.places.visible.collectAsState()
    val focus by app.mapFocus.collectAsState()
    var selectedPlace by remember { mutableStateOf<Place?>(null) }
    var placesMenu by remember { mutableStateOf(false) }
    var lastLoc by remember { mutableStateOf<android.location.Location?>(null) }
    var speciesRegion by remember { mutableStateOf<RegionDef?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf<app.rucksack.search.SearchHit?>(null) }
    val currentSets by androidx.compose.runtime.rememberUpdatedState(placeSets)

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.cameraPosition = loadCamera(ctx)
            m.addOnMapClickListener { p ->
                val sp = m.projection.toScreenLocation(p)
                val r = 28f * ctx.resources.displayMetrics.density
                val hits = m.queryRenderedFeatures(android.graphics.RectF(sp.x - r, sp.y - r, sp.x + r, sp.y + r), *MapLayers.placeLayerIds)
                val key = hits.firstOrNull()?.getStringProperty("id")
                selectedPlace = key?.let { MapLayers.findPlace(currentSets, it) }
                key != null
            }
            m.cameraPosition.target?.let { t -> app.viewCenter = t.latitude to t.longitude }
            m.addOnCameraIdleListener {
                saveCamera(ctx, m.cameraPosition)
                m.cameraPosition.target?.let { t -> app.viewCenter = t.latitude to t.longitude }
                val b = m.projection.visibleRegion.latLngBounds
                onBounds(ViewBounds(b.getLonWest(), b.getLatSouth(), b.getLonEast(), b.getLatNorth(), m.cameraPosition.zoom))
            }
        }
    }

    // Stil (neu) laden, wenn Karten dazukommen oder wegfallen
    val labels = Lang.current.mapLabels
    LaunchedEffect(map, version, dark, labels) {
        val m = map ?: return@LaunchedEffect
        val url = "${lib.server.baseUrl}/${if (labels != "de") "$labels/" else ""}style-${if (dark) "dark" else "light"}.json?v=$version"
        m.setStyle(Style.Builder().fromUri(url)) { s -> style = s }
    }

    // Notfall-Orte einzeichnen (nach jedem neuen Stil)
    val placesVersion by app.places.version.collectAsState()
    LaunchedEffect(style, placesVersion) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        try {
            MapLayers.showPlaces(s, "${lib.server.baseUrl}/places.geojson?v=$placesVersion", visibleKinds, dark)
        } catch (e: Exception) {
            android.util.Log.w("MapScreen", "Orte", e)
        }
    }
    LaunchedEffect(style, visibleKinds) {
        val s = style ?: return@LaunchedEffect
        if (s.isFullyLoaded) MapLayers.setVisible(s, visibleKinds)
    }
    // Stecknadel des Suchtreffers
    LaunchedEffect(style, pin) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        val p = pin
        try {
            if (p != null) MapLayers.showPin(s, p.lat, p.lon) else MapLayers.hidePin(s)
        } catch (e: Exception) {
            android.util.Log.w("MapScreen", "Stecknadel", e)
        }
    }
    // Verbreitung einer Art einfärben und Karte darauf ausrichten
    var fittedFocus by remember { mutableStateOf<MapFocus?>(null) }
    LaunchedEffect(style, focus) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        val f = focus
        if (f == null) {
            MapLayers.hideRange(s)
            return@LaunchedEffect
        }
        val regions = lib.regions.filter { it.id in f.regionIds }
        MapLayers.showRange(s, regions)
        val m = map
        if (m != null && fittedFocus != f && regions.isNotEmpty()) {
            fittedFocus = f
            val west = regions.minOf { it.area.minLon }.coerceAtLeast(-179.0)
            val east = regions.maxOf { it.area.maxLon }.coerceAtMost(179.0)
            val south = regions.minOf { it.area.minLat }.coerceAtLeast(-80.0)
            val north = regions.maxOf { it.area.maxLat }.coerceAtMost(84.0)
            try {
                val b = org.maplibre.android.geometry.LatLngBounds.from(north, east, south, west)
                m.animateCamera(CameraUpdateFactory.newLatLngBounds(b, (48 * ctx.resources.displayMetrics.density).toInt()))
            } catch (e: Exception) {
                android.util.Log.w("MapScreen", "Ausschnitt", e)
            }
        }
    }

    // --- Eigener Standort ---
    val device = remember { DeviceLocation(ctx) }
    var locStatus by remember { mutableStateOf<String?>(null) }
    var gotFix by remember { mutableStateOf(false) }
    var wantLocation by remember { mutableStateOf(false) }
    var askEnable by remember { mutableStateOf(false) }
    val active = LocalTabActive.current

    fun startLocation() {
        val m = map
        val s = style
        if (m == null || s == null) {
            locStatus = tr("Die Karte lädt noch …", "The map is still loading …")
            return
        }
        if (!device.isEnabled()) {
            askEnable = true
            return
        }
        val lc = activateLocation(ctx, m, s) ?: run {
            locStatus = tr("Standort kann nicht angezeigt werden.", "Location cannot be shown.")
            return
        }
        wantLocation = true
        lc.cameraMode = CameraMode.TRACKING
        val last = device.lastKnown()
        if (last != null) {
            lc.forceLocationUpdate(last)
            lastLoc = last
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.latitude, last.longitude), maxOf(m.cameraPosition.zoom, 14.0)))
        }
        gotFix = false
        locStatus = tr("Standort wird gesucht …", "Finding your location …")
        device.start { loc ->
            try {
                if (lc.isLocationComponentActivated) lc.forceLocationUpdate(loc)
                lastLoc = loc
            } catch (e: Exception) {
                android.util.Log.w("MapScreen", "Standort", e)
            }
            if (!gotFix) {
                gotFix = true
                locStatus = null
                if (last == null || last.distanceTo(loc) > 200) {
                    m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), maxOf(m.cameraPosition.zoom, 14.0)))
                }
            }
        }
    }

    // Kein Signal nach einer Weile: Hinweis
    LaunchedEffect(locStatus, gotFix) {
        if (wantLocation && !gotFix && locStatus != null) {
            kotlinx.coroutines.delay(25_000)
            if (!gotFix) locStatus = tr(
                "Noch kein Standort. Im Freien klappt es mit GPS am besten – das braucht kein Internet.",
                "No location yet. GPS works best outdoors – it does not need internet.",
            )
        }
    }
    // Nur messen, solange die Karte zu sehen ist (Akku)
    LaunchedEffect(active, style) {
        if (!active) device.stop() else if (wantLocation && !device.running && style != null) startLocation()
    }
    DisposableEffect(Unit) { onDispose { device.stop() } }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) startLocation()
        else locStatus = tr("Ohne Erlaubnis kann die App den Standort nicht zeigen.", "Without permission the app cannot show your location.")
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // Knöpfe oben links: Notfall-Orte, «Was lebt hier?»
        Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.FilledTonalIconButton(onClick = { searchOpen = true }) {
                    Icon(Icons.Filled.Search, contentDescription = tr("Suchen", "Search"))
                }
                Box {
                    FilledTonalButton(onClick = { placesMenu = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        PlaceIcon(PlaceKind.HOSPITAL, 18)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("Orte", "Places"))
                    }
                    PlacesMenu(expanded = placesMenu, onDismiss = { placesMenu = false }, onManage = onOpenManager)
                }
                FilledTonalButton(onClick = {
                    val t = map?.cameraPosition?.target
                    val here = lastLoc?.takeIf { (map?.cameraPosition?.zoom ?: 0.0) < 4.0 }
                    val r = when {
                        t != null -> app.atlas.regionAt(t.longitude, t.latitude)
                        here != null -> app.atlas.regionAt(here.longitude, here.latitude)
                        else -> null
                    }
                    if (r != null) speciesRegion = r
                    else locStatus = tr("Verschiebe die Karte so, dass die Mitte in einem Land liegt.", "Move the map so that its centre is inside a country.")
                }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(LeafIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Was lebt hier?", "What lives here?"))
                }
            }
            pin?.let { h ->
                InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null, tint = androidx.compose.ui.graphics.Color(0xFFC62828))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(h.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            if (h.context.isNotBlank()) Text(h.context, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                        IconButton(onClick = { pin = null }) { Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close")) }
                    }
                }
            }
            focus?.let { f ->
                InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp).background(androidx.compose.ui.graphics.Color(0xFF2E9E6A)))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr("Verbreitung: ", "Distribution: ") + f.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(f.subtitle + tr(" (Beobachtungen seit 2000, GBIF)", " (observations since 2000, GBIF)"), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { app.mapFocus.value = null }) { Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close")) }
                    }
                }
            }
        }

        if (searchOpen) {
            MapSearchPanel(
                center = {
                    val t = map?.cameraPosition?.target
                    (t?.latitude ?: lastLoc?.latitude ?: 47.0) to (t?.longitude ?: lastLoc?.longitude ?: 8.0)
                },
                hasMaps = files.isNotEmpty(),
                onPick = { h ->
                    pin = h
                    searchOpen = false
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(h.lat, h.lon), h.zoom), 900)
                },
                onClose = { searchOpen = false },
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
            )
        }

        if (files.isEmpty() && !searchOpen) {
            InfoCard(Modifier.align(Alignment.Center).padding(24.dp)) {
                Text(tr("Noch keine Offline-Karten", "No offline maps yet"), fontWeight = FontWeight.SemiBold)
                Text(
                    tr("Lade die Weltkarte als Übersicht und die Länder, die du brauchst. Danach funktioniert die Karte ohne Internet.", "Download the world overview and the countries you need. After that the map works without internet."),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onOpenManager) { Text(tr("Karten herunterladen", "Download maps")) }
            }
        }

        val running = jobs.firstOrNull { it.state == JobState.DOWNLOADING || it.state == JobState.PLANNING }
        if (running != null) {
            InfoCard(Modifier.align(Alignment.TopCenter).padding(start = 12.dp, end = 12.dp, top = if (focus != null) 150.dp else 64.dp)) {
                Text(
                    (if (running.state == JobState.PLANNING) tr("${running.name}: wird vorbereitet …", "${running.name}: preparing …") else tr("${running.name} wird geladen", "Loading ${running.name}")) +
                        if (running.parts > 1) " (Teil ${running.part}/${running.parts})" else "",
                    fontWeight = FontWeight.SemiBold,
                )
                if (running.total > 0) {
                    LinearProgressIndicator(progress = { running.progress }, modifier = Modifier.fillMaxWidth())
                    Text(tr("${formatBytes(running.done)} von ${formatBytes(running.total)}", "${formatBytes(running.done)} of ${formatBytes(running.total)}"), style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val waiting = jobs.count { it.state == JobState.WAITING }
                if (waiting > 0) Text(tr("Danach noch $waiting weitere", "Then $waiting more"), style = MaterialTheme.typography.bodySmall)
            }
        }

        selectedPlace?.let { p ->
            PlaceCard(p, lastLoc, onClose = { selectedPlace = null }, modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 72.dp, bottom = 80.dp))
        }
        speciesRegion?.let { r -> SpeciesListDialog(r) { speciesRegion = null } }

        locStatus?.let { msg ->
            InfoCard(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 72.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (wantLocation && !gotFix && msg == tr("Standort wird gesucht …", "Finding your location …")) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f, fill = false))
                    IconButton(onClick = { locStatus = null }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close"), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        if (askEnable) {
            AlertDialog(
                onDismissRequest = { askEnable = false },
                title = { Text(tr("Standort ist ausgeschaltet", "Location is off")) },
                text = { Text(tr(
                    "Schalte den Standort in den Einstellungen des Handys ein. GPS funktioniert auch ohne Internet. Die App sendet deinen Standort nirgends hin.",
                    "Turn on location in the phone settings. GPS also works without internet. The app does not send your location anywhere.",
                )) },
                confirmButton = {
                    TextButton(onClick = {
                        askEnable = false
                        try {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        } catch (_: Exception) {}
                    }) { Text(tr("Einstellungen öffnen", "Open settings")) }
                },
                dismissButton = { TextButton(onClick = { askEnable = false }) { Text(tr("Abbrechen", "Cancel")) } },
            )
        }

        Column(
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SmallFloatingActionButton(onClick = {
                if (hasLocationPermission(ctx)) startLocation()
                else locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Icon(Icons.Filled.LocationOn, contentDescription = tr("Mein Standort", "My location")) }
            ExtendedFloatingActionButton(onClick = onOpenManager) { Text(tr("Karten verwalten", "Manage maps")) }
        }
    }
}

@Composable
private fun rememberMapViewWithLifecycle(): MapView {
    val ctx = LocalContext.current
    val mapView = remember { MapView(ctx).apply { onCreate(null) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}

private fun hasLocationPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Standort-Punkt der Karte einschalten. Die Positionen kommen von [DeviceLocation], nicht von MapLibre. */
@SuppressLint("MissingPermission")
private fun activateLocation(ctx: Context, map: MapLibreMap, style: Style): org.maplibre.android.location.LocationComponent? = try {
    val lc = map.locationComponent
    if (!lc.isLocationComponentActivated) {
        lc.activateLocationComponent(
            LocationComponentActivationOptions.builder(ctx, style).useDefaultLocationEngine(false).build()
        )
    }
    lc.isLocationComponentEnabled = true
    lc.renderMode = RenderMode.COMPASS
    lc
} catch (e: Exception) {
    android.util.Log.w("MapScreen", "Standort", e)
    null
}

private fun loadCamera(ctx: Context): CameraPosition {
    val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)
    return CameraPosition.Builder()
        // Ohne gespeicherte Ansicht: ganz Europa
        .target(LatLng(p.getFloat("lat", 50.5f).toDouble(), p.getFloat("lon", 12.0f).toDouble()))
        .zoom(p.getFloat("zoom", 3.3f).toDouble())
        .build()
}

private fun saveCamera(ctx: Context, c: CameraPosition) {
    val t = c.target ?: return
    ctx.getSharedPreferences("map", Context.MODE_PRIVATE).edit()
        .putFloat("lat", t.latitude.toFloat())
        .putFloat("lon", t.longitude.toFloat())
        .putFloat("zoom", c.zoom.toFloat())
        .apply()
}

/** Ab Android 13 braucht die Fortschrittsanzeige eine Erlaubnis für Mitteilungen. */
fun needsNotificationPermission(ctx: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
