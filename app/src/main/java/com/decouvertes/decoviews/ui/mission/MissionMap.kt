package com.decouvertes.decoviews.ui.mission

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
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
import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.RallyPoint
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
    dangerRuns: List<List<Pair<Double, Double>>> = emptyList(),
    cursor: Pair<Double, Double>? = null,
    rallyPoints: List<RallyPoint> = emptyList(),
    selectedRallyKey: Long? = null,
    onRallyTap: (Long) -> Unit = {},
    onRallyDragged: (Long, Double, Double) -> Unit = { _, _, _ -> },
    onMapTap: (Double, Double) -> Unit,
    onItemTap: (Long) -> Unit,
    onItemDragged: (Long, Double, Double) -> Unit,
    modifier: Modifier = Modifier,
    /** False = view only (no adding, selecting or dragging waypoints). */
    editable: Boolean = true,
    /** Keep the vehicle centred as it moves. */
    followVehicle: Boolean = false,
    /** Restore/save the camera (the planner does; the mini-map only reads it as a start point). */
    rememberCamera: Boolean = true,
    /** Called when the pilot touches the map (e.g. to stop following the drone). */
    onUserGesture: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tap by rememberUpdatedState(onMapTap)
    val itemTap by rememberUpdatedState(onItemTap)
    val itemDrag by rememberUpdatedState(onItemDragged)
    val gesture by rememberUpdatedState(onUserGesture)
    val rallyTap by rememberUpdatedState(onRallyTap)
    val rallyDrag by rememberUpdatedState(onRallyDragged)

    val controller = remember {
        MapController(
            context,
            onMapTap = { lat, lon -> tap(lat, lon) },
            onItemTap = { itemTap(it) },
            onItemDragged = { key, lat, lon -> itemDrag(key, lat, lon) },
            editable = editable,
            rememberCamera = rememberCamera,
            onUserGesture = { gesture() },
            onRallyTap = { rallyTap(it) },
            onRallyDragged = { key, lat, lon -> rallyDrag(key, lat, lon) }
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
    LaunchedEffect(followVehicle) {
        controller.follow = followVehicle
        if (followVehicle) vehicle?.let { controller.map.controller.animateTo(GeoPoint(it.lat, it.lon)) }
    }
    LaunchedEffect(dangerRuns) { controller.setDanger(dangerRuns) }
    LaunchedEffect(rallyPoints, selectedRallyKey) { controller.setRally(rallyPoints, selectedRallyKey) }
    LaunchedEffect(cursor) { controller.setCursor(cursor) }
    LaunchedEffect(layer) { controller.map.setTileSource(layer.source) }

    // clipToBounds: MapView draws tiles past its bounds otherwise (over the header and tabs)
    AndroidView(factory = { controller.map }, modifier = modifier.clipToBounds())
}

/** Owns the MapView and its overlays. All calls happen on the main thread. */
private class MapController(
    private val context: Context,
    private val onMapTap: (Double, Double) -> Unit,
    private val onItemTap: (Long) -> Unit,
    private val onItemDragged: (Long, Double, Double) -> Unit,
    private val editable: Boolean,
    private val rememberCamera: Boolean,
    private val onUserGesture: () -> Unit,
    private val onRallyTap: (Long) -> Unit,
    private val onRallyDragged: (Long, Double, Double) -> Unit
) {
    /** Re-centre on the vehicle at every position update. */
    var follow = false

    private val density = context.resources.displayMetrics.density
    private val icons = HashMap<String, BitmapDrawable>()
    private val itemMarkers = mutableListOf<Marker>()
    private var homeMarker: Marker? = null
    private var vehicleMarker: Marker? = null
    // Already looking at a remembered area: don't jump when the first waypoint is added
    private var centeredOnce = rememberCamera && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_LAT)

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
        if (editable) {
            overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                    onMapTap(p.latitude, p.longitude)
                    return true
                }

                override fun longPressHelper(p: GeoPoint): Boolean = false
            }))
        }
        @SuppressLint("ClickableViewAccessibility") // observe only; the map still handles the touch
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onUserGesture()
            false
        }
        // "© OpenStreetMap contributors" (required), bottom-right so it isn't covered by the stats
        overlays.add(CopyrightOverlay(context).apply {
            setAlignRight(true)
            if (!editable) setTextSize(7) // mini-map: keep the required credit, but small
        })
    }

    // Where the drone has flown (most recent points), drawn under the route
    private val trail = Polyline(map).apply {
        outlinePaint.color = android.graphics.Color.argb(200, 255, 255, 255)
        outlinePaint.strokeWidth = 2.5f * density
        outlinePaint.isAntiAlias = true
        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
        setOnClickListener { _, _, _ -> false }
    }.also { map.overlays.add(it) }
    private val trailPoints = ArrayList<GeoPoint>()

    private val rallyMarkers = mutableListOf<Marker>()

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
        // Dense missions (e.g. after terrain following): number a point only if it is far
        // enough from the last numbered one (plus the ends and selected/active points);
        // the rest become small dots so labels never pile up on steep sections
        val dense = items.count { it.isOnMap } > DENSE_MISSION
        val lastOnMap = items.indexOfLast { it.isOnMap }
        var lastLabelled: GeoPoint? = null
        items.forEachIndexed { index, item ->
            if (!item.isOnMap) return@forEachIndexed
            val point = GeoPoint(item.latitude, item.longitude)
            points += point
            val style = when {
                item.key == selectedKey -> Style.SELECTED
                index == activeIndex -> Style.ACTIVE
                else -> Style.NORMAL
            }
            val farFromLastLabel = lastLabelled?.let { it.distanceToAsDouble(point) >= DENSE_LABEL_SPACING_M } ?: true
            val labelled = !dense || style != Style.NORMAL || index == lastOnMap || farFromLastLabel
            if (labelled) lastLabelled = point
            val marker = Marker(map).apply {
                position = point
                icon = if (labelled) numberIcon((index + 1).toString(), style) else dotIcon()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                isDraggable = editable // long-press, then drag
                setOnMarkerClickListener { _, _ -> if (editable) onItemTap(item.key); true }
                setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDrag(marker: Marker) = Unit
                    override fun onMarkerDragStart(marker: Marker) = Unit
                    override fun onMarkerDragEnd(marker: Marker) {
                        onItemDragged(item.key, marker.position.latitude, marker.position.longitude)
                    }
                })
            }
            if (!labelled) marker.id = DOT_ID
            itemMarkers += marker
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
        // Dots underneath, numbered markers on top so labels are never cut
        map.overlays.addAll(itemMarkers.filter { it.id == DOT_ID })
        map.overlays.addAll(itemMarkers.filter { it.id != DOT_ID })
        rallyMarkers.forEach { map.overlays.remove(it); map.overlays.add(it) }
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

    private val dangerLines = mutableListOf<Polyline>()
    private var cursorMarker: Marker? = null

    /** Parts of the route that pass too close to the ground, drawn in red over the route. */
    fun setDanger(runs: List<List<Pair<Double, Double>>>) {
        dangerLines.forEach { map.overlays.remove(it) }
        dangerLines.clear()
        runs.forEach { run ->
            dangerLines += Polyline(map).apply {
                setPoints(run.map { GeoPoint(it.first, it.second) })
                outlinePaint.color = HudDanger.toArgb()
                outlinePaint.strokeWidth = 7f * density
                outlinePaint.strokeCap = Paint.Cap.ROUND
                setOnClickListener { _, _, _ -> false }
            }
        }
        // Just above the normal route, below the markers
        val routeIndex = map.overlays.indexOf(route)
        map.overlays.addAll(if (routeIndex >= 0) routeIndex + 1 else map.overlays.size, dangerLines)
        map.invalidate()
    }

    /** Rally points: violet "R1", "R2"... markers, draggable when the map is editable. */
    fun setRally(points: List<RallyPoint>, selectedKey: Long?) {
        rallyMarkers.forEach { map.overlays.remove(it) }
        rallyMarkers.clear()
        points.forEachIndexed { index, point ->
            rallyMarkers += Marker(map).apply {
                position = GeoPoint(point.latitude, point.longitude)
                icon = numberIcon("R${index + 1}", if (point.key == selectedKey) Style.RALLY_SELECTED else Style.RALLY)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                isDraggable = editable
                setOnMarkerClickListener { _, _ -> if (editable) onRallyTap(point.key); true }
                setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDrag(marker: Marker) = Unit
                    override fun onMarkerDragStart(marker: Marker) = Unit
                    override fun onMarkerDragEnd(marker: Marker) {
                        onRallyDragged(point.key, marker.position.latitude, marker.position.longitude)
                    }
                })
            }
        }
        map.overlays.addAll(rallyMarkers)
        vehicleMarker?.let { map.overlays.remove(it); map.overlays.add(it) }
        map.invalidate()
    }

    /** Point being inspected on the terrain graph. */
    fun setCursor(position: Pair<Double, Double>?) {
        if (position == null) {
            cursorMarker?.let { map.overlays.remove(it) }
            cursorMarker = null
        } else {
            val marker = cursorMarker ?: Marker(map).apply {
                icon = numberIcon("•", Style.SELECTED)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                setOnMarkerClickListener { _, _ -> true }
                map.overlays.add(this)
                cursorMarker = this
            }
            marker.position = GeoPoint(position.first, position.second)
        }
        map.invalidate()
    }

    fun saveCamera() {
        if (!rememberCamera) return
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
            val last = trailPoints.lastOrNull()
            if (last == null || last.distanceToAsDouble(marker.position) > TRAIL_MIN_STEP_M) {
                trailPoints += GeoPoint(vehicle.lat, vehicle.lon)
                if (trailPoints.size > TRAIL_MAX_POINTS) trailPoints.subList(0, trailPoints.size - TRAIL_MAX_POINTS).clear()
                trail.setPoints(trailPoints)
            }
            if (follow) map.controller.setCenter(marker.position)
            if (!centeredOnce) {
                centeredOnce = true
                map.controller.setZoom(17.0)
                map.controller.setCenter(marker.position)
            }
        }
        map.invalidate()
    }

    private enum class Style { NORMAL, SELECTED, ACTIVE, HOME, RALLY, RALLY_SELECTED }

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
            Style.RALLY -> Triple(RallyColor, HudText, HudBackground)
            Style.RALLY_SELECTED -> Triple(HudText, RallyColor, HudBackground)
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

    private fun dotIcon(): BitmapDrawable = icons.getOrPut("dot") {
        val size = (12 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val r = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = HudBackground.toArgb()
        canvas.drawCircle(r, r, r - density, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = HudAccent.toArgb()
        canvas.drawCircle(r, r, r - density, paint)
        BitmapDrawable(context.resources, bmp)
    }

    /**
     * Quadcopter seen from above with the nose pointing up: yellow front arms/rotors,
     * red body with a white nose arrow. The marker rotates it to the drone's heading.
     */
    private fun vehicleIcon(): BitmapDrawable {
        val size = (46 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = size / 2f
        val arm = size * 0.33f
        val rotor = size * 0.15f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Shadow halo so the icon stands out on any map
        paint.color = android.graphics.Color.argb(90, 0, 0, 0)
        canvas.drawCircle(c, c, size * 0.48f, paint)

        // Rotor positions (X frame); the first two are the front
        val rotors = listOf(
            c - arm to c - arm, c + arm to c - arm,
            c + arm to c + arm, c - arm to c + arm
        )
        rotors.forEachIndexed { i, (x, y) ->
            val front = i < 2
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3.5f * density
            paint.color = if (front) HudAccent.toArgb() else android.graphics.Color.WHITE
            canvas.drawLine(c, c, x, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = android.graphics.Color.argb(170, 20, 20, 20)
            canvas.drawCircle(x, y, rotor, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = if (front) HudAccent.toArgb() else android.graphics.Color.WHITE
            canvas.drawCircle(x, y, rotor, paint)
        }

        // Body
        paint.style = Paint.Style.FILL
        paint.color = HudDanger.toArgb()
        canvas.drawCircle(c, c, size * 0.13f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(c, c, size * 0.13f, paint)

        // Nose arrow
        paint.style = Paint.Style.FILL
        val nose = Path().apply {
            moveTo(c, c - size * 0.12f)
            lineTo(c + size * 0.06f, c + size * 0.02f)
            lineTo(c - size * 0.06f, c + size * 0.02f)
            close()
        }
        canvas.drawPath(nose, paint)
        return BitmapDrawable(context.resources, bmp)
    }
}

private const val PREFS = "mission_map"
private const val KEY_LAT = "lat"
private const val KEY_LON = "lon"
private const val KEY_ZOOM = "zoom"

/** Above this many map waypoints, most markers are drawn as small dots. */
private const val DENSE_MISSION = 30

/** Rally point colour (distinct from waypoints and home). */
private val RallyColor = androidx.compose.ui.graphics.Color(0xFFB39DFF)

/** Flight trail: add a point after this many metres; keep at most this many. */
private const val TRAIL_MIN_STEP_M = 3.0
private const val TRAIL_MAX_POINTS = 3000

/** Marker id used to tell dot markers from numbered ones when layering. */
private const val DOT_ID = "dot"

/** Minimum distance between numbered markers on dense missions. */
private const val DENSE_LABEL_SPACING_M = 150.0
