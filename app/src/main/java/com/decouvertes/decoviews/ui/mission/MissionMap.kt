package com.decouvertes.decoviews.ui.mission

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.ui.theme.*
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/** Base maps available without an API key. */
enum class MapLayer(val label: String, val source: OnlineTileSourceBase) {
    STREET("Street", TileSourceFactory.MAPNIK),
    TOPO("Topo", TileSourceFactory.OpenTopo)
}

data class MapPosition(val lat: Double, val lon: Double, val heading: Float = 0f)

/** Imperative handle for camera moves requested by the UI (center on drone, fit mission). */
class MissionMapCamera {
    internal var map: MapView? = null

    fun centerOn(lat: Double, lon: Double, zoom: Double = 17.0) {
        map?.controller?.animateTo(GeoPoint(lat, lon), zoom, 600L)
    }

    fun fit(points: List<Pair<Double, Double>>) {
        val map = map ?: return
        when (points.size) {
            0 -> Unit
            1 -> centerOn(points[0].first, points[0].second)
            else -> {
                val box = BoundingBox.fromGeoPointsSafe(points.map { GeoPoint(it.first, it.second) })
                map.zoomToBoundingBox(box.increaseByScale(1.3f), true, 80)
            }
        }
    }
}

/**
 * OpenStreetMap view (osmdroid) showing the mission route, numbered waypoints (drag to
 * move), home and the live vehicle. Taps on empty map are reported through [onMapTap].
 */
@Composable
fun MissionMap(
    items: List<MissionItem>,
    selectedKey: Long?,
    activeIndex: Int?,
    home: MapPosition?,
    vehicle: MapPosition?,
    layer: MapLayer,
    camera: MissionMapCamera,
    onMapTap: (Double, Double) -> Unit,
    onItemTap: (Long) -> Unit,
    onItemDragged: (Long, Double, Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tap by rememberUpdatedState(onMapTap)
    val itemTap by rememberUpdatedState(onItemTap)
    val itemDrag by rememberUpdatedState(onItemDragged)

    val controller = remember {
        MapController(
            context,
            onMapTap = { lat, lon -> tap(lat, lon) },
            onItemTap = { itemTap(it) },
            onItemDragged = { key, lat, lon -> itemDrag(key, lat, lon) }
        )
    }

    // osmdroid needs the host lifecycle for its tile threads
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.map.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    controller.saveCamera()
                    controller.map.onPause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        camera.map = controller.map
        onDispose {
            lifecycle.removeObserver(observer)
            camera.map = null
            controller.saveCamera()
            controller.map.onDetach()
        }
    }

    LaunchedEffect(items, selectedKey, activeIndex, home) { controller.setMission(items, selectedKey, activeIndex, home) }
    LaunchedEffect(vehicle) { controller.setVehicle(vehicle) }
    LaunchedEffect(layer) { controller.map.setTileSource(layer.source) }

    // clipToBounds: MapView draws tiles past its bounds otherwise (over the header and tabs)
    AndroidView(factory = { controller.map }, modifier = modifier.clipToBounds())
}

/** Owns the MapView and its overlays. All calls happen on the main thread. */
private class MapController(
    private val context: Context,
    private val onMapTap: (Double, Double) -> Unit,
    private val onItemTap: (Long) -> Unit,
    private val onItemDragged: (Long, Double, Double) -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private val icons = HashMap<String, BitmapDrawable>()
    private val itemMarkers = mutableListOf<Marker>()
    private var homeMarker: Marker? = null
    private var vehicleMarker: Marker? = null
    private var centeredOnce = false

    val map: MapView = MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        isTilesScaledToDpi = true
        minZoomLevel = 3.0
        maxZoomLevel = 20.0
        // Start where the pilot last looked (instead of 0,0 off Africa)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_LAT)) {
            controller.setZoom(prefs.getFloat(KEY_ZOOM, 15f).toDouble())
            controller.setCenter(GeoPoint(prefs.getFloat(KEY_LAT, 0f).toDouble(), prefs.getFloat(KEY_LON, 0f).toDouble()))
        } else {
            controller.setZoom(3.0)
        }
        overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                onMapTap(p.latitude, p.longitude)
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean = false
        }))
        // "© OpenStreetMap contributors" (required), bottom-right so it isn't covered by the stats
        overlays.add(CopyrightOverlay(context).apply { setAlignRight(true) })
    }

    private val route = Polyline(map).apply {
        outlinePaint.color = HudAccent.toArgb()
        outlinePaint.strokeWidth = 4f * density
        outlinePaint.isAntiAlias = true
        setOnClickListener { _, _, _ -> false }
    }.also { map.overlays.add(it) }

    fun setMission(items: List<MissionItem>, selectedKey: Long?, activeIndex: Int?, home: MapPosition?) {
        itemMarkers.forEach { map.overlays.remove(it) }
        itemMarkers.clear()

        // Route: home, then every item with a position
        val points = mutableListOf<GeoPoint>()
        home?.let { points += GeoPoint(it.lat, it.lon) }
        items.forEachIndexed { index, item ->
            if (!item.isOnMap) return@forEachIndexed
            val point = GeoPoint(item.latitude, item.longitude)
            points += point
            val style = when {
                item.key == selectedKey -> Style.SELECTED
                index == activeIndex -> Style.ACTIVE
                else -> Style.NORMAL
            }
            itemMarkers += Marker(map).apply {
                position = point
                icon = numberIcon((index + 1).toString(), style)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                isDraggable = true // long-press, then drag
                setOnMarkerClickListener { _, _ -> onItemTap(item.key); true }
                setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDrag(marker: Marker) = Unit
                    override fun onMarkerDragStart(marker: Marker) = Unit
                    override fun onMarkerDragEnd(marker: Marker) {
                        onItemDragged(item.key, marker.position.latitude, marker.position.longitude)
                    }
                })
            }
        }
        route.setPoints(points)

        homeMarker?.let { map.overlays.remove(it) }
        homeMarker = home?.let {
            Marker(map).apply {
                position = GeoPoint(it.lat, it.lon)
                icon = numberIcon("H", Style.HOME)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                setOnMarkerClickListener { _, _ -> true }
            }
        }

        // Order: route under markers, vehicle on top
        homeMarker?.let { map.overlays.add(it) }
        map.overlays.addAll(itemMarkers)
        vehicleMarker?.let { map.overlays.remove(it); map.overlays.add(it) }

        if (!centeredOnce && points.isNotEmpty()) {
            centeredOnce = true
            if (points.size == 1) {
                map.controller.setZoom(17.0)
                map.controller.setCenter(points[0])
            } else {
                map.post { map.zoomToBoundingBox(BoundingBox.fromGeoPointsSafe(points).increaseByScale(1.3f), false, 80) }
            }
        }
        map.invalidate()
    }

    fun saveCamera() {
        val center = map.mapCenter
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_LAT, center.latitude.toFloat())
            .putFloat(KEY_LON, center.longitude.toFloat())
            .putFloat(KEY_ZOOM, map.zoomLevelDouble.toFloat())
            .apply()
    }

    fun setVehicle(vehicle: MapPosition?) {
        if (vehicle == null) {
            vehicleMarker?.let { map.overlays.remove(it) }
            vehicleMarker = null
        } else {
            val marker = vehicleMarker ?: Marker(map).apply {
                icon = vehicleIcon()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                isFlat = true
                infoWindow = null
                setOnMarkerClickListener { _, _ -> true }
                map.overlays.add(this)
                vehicleMarker = this
            }
            marker.position = GeoPoint(vehicle.lat, vehicle.lon)
            marker.rotation = -vehicle.heading // osmdroid rotates counter-clockwise
            if (!centeredOnce) {
                centeredOnce = true
                map.controller.setZoom(17.0)
                map.controller.setCenter(marker.position)
            }
        }
        map.invalidate()
    }

    private enum class Style { NORMAL, SELECTED, ACTIVE, HOME }

    private fun numberIcon(text: String, style: Style): BitmapDrawable = icons.getOrPut("$text/$style") {
        val size = (30 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val r = size / 2f
        val (fill, ring, textColor) = when (style) {
            Style.SELECTED -> Triple(HudAccent, HudBackground, HudBackground)
            Style.ACTIVE -> Triple(HudOk, HudBackground, HudBackground)
            Style.HOME -> Triple(HudOk, HudText, HudBackground)
            Style.NORMAL -> Triple(HudBackground, HudAccent, HudText)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = fill.toArgb()
        canvas.drawCircle(r, r, r - 2 * density, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * density
        paint.color = ring.toArgb()
        canvas.drawCircle(r, r, r - 2 * density, paint)
        paint.style = Paint.Style.FILL
        paint.color = textColor.toArgb()
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = (if (text.length > 2) 10 else 13) * density
        canvas.drawText(text, r, r - (paint.descent() + paint.ascent()) / 2, paint)
        BitmapDrawable(context.resources, bmp)
    }

    private fun vehicleIcon(): BitmapDrawable {
        val size = (34 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val s = size.toFloat()
        val arrow = Path().apply {
            moveTo(s / 2, s * 0.06f)
            lineTo(s * 0.86f, s * 0.9f)
            lineTo(s / 2, s * 0.7f)
            lineTo(s * 0.14f, s * 0.9f)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = HudDanger.toArgb()
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = android.graphics.Color.WHITE
        canvas.drawPath(arrow, paint)
        return BitmapDrawable(context.resources, bmp)
    }
}

private const val PREFS = "mission_map"
private const val KEY_LAT = "lat"
private const val KEY_LON = "lon"
private const val KEY_ZOOM = "zoom"
