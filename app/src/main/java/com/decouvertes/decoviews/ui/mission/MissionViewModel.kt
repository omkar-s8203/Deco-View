package com.decouvertes.decoviews.ui.mission

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.CMD_NAV_RALLY_POINT
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.RallyPoint
import com.decouvertes.decoviews.model.MissionTransfer
import com.decouvertes.decoviews.model.WaypointFile
import com.decouvertes.decoviews.telemetry.BluetoothMavlinkManager
import com.decouvertes.decoviews.telemetry.MissionManager
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import com.decouvertes.decoviews.telemetry.VehicleModeMapper
import com.decouvertes.decoviews.terrain.TerrainFixer
import com.decouvertes.decoviews.terrain.TerrainPath
import com.decouvertes.decoviews.terrain.TerrainProfile
import com.decouvertes.decoviews.terrain.TerrainTiles
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.dronefleet.mavlink.common.MavCmd
import io.dronefleet.mavlink.common.MavMissionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/** Editable mission plan plus transfers to/from the vehicle, .waypoints files and the terrain profile. */
@OptIn(FlowPreview::class)
@HiltViewModel
class MissionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val missionManager: MissionManager,
    private val telemetryRepository: TelemetryRepository,
    private val link: BluetoothMavlinkManager,
    private val terrainTiles: TerrainTiles
) : ViewModel() {

    private val _items = MutableStateFlow<List<MissionItem>>(emptyList())
    val items: StateFlow<List<MissionItem>> = _items.asStateFlow()

    private val _selectedKey = MutableStateFlow<Long?>(null)
    val selectedKey: StateFlow<Long?> = _selectedKey.asStateFlow()

    /** Altitude (m above home) given to new items. */
    private val _defaultAltitude = MutableStateFlow(30f)
    val defaultAltitude: StateFlow<Float> = _defaultAltitude.asStateFlow()

    /** Cruise speed used for the time estimate. */
    private val _cruiseSpeed = MutableStateFlow(5f)
    val cruiseSpeed: StateFlow<Float> = _cruiseSpeed.asStateFlow()

    /** Home loaded from a file or read from the vehicle (used when the vehicle hasn't sent one). */
    private val _plannedHome = MutableStateFlow<Pair<Double, Double>?>(null)
    val plannedHome: StateFlow<Pair<Double, Double>?> = _plannedHome.asStateFlow()

    val transfer: StateFlow<MissionTransfer> = missionManager.transfer

    /** One-off messages for the UI (file errors etc.). */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    // --- Editing -----------------------------------------------------------------

    fun addWaypoint(lat: Double, lon: Double, command: MissionCommand = MissionCommand.WAYPOINT) {
        val item = MissionItem(
            key = MissionItem.newKey(),
            commandId = command.id,
            latitude = lat,
            longitude = lon,
            altitude = _defaultAltitude.value
        )
        insertAfterSelection(item)
    }

    /** Adds an item that doesn't need a map position (takeoff, RTL, speed, delay). */
    fun addCommand(command: MissionCommand) {
        val item = MissionItem(
            key = MissionItem.newKey(),
            commandId = command.id,
            altitude = if (command == MissionCommand.TAKEOFF) _defaultAltitude.value else 0f,
            param2 = if (command == MissionCommand.CHANGE_SPEED) _cruiseSpeed.value else 0f,
            param1 = if (command == MissionCommand.CHANGE_SPEED) 1f else 0f // 1 = ground speed
        )
        if (command == MissionCommand.TAKEOFF) {
            // Takeoff belongs at the start of the mission
            _items.update { listOf(item) + it }
            _selectedKey.value = item.key
        } else {
            insertAfterSelection(item)
        }
    }

    private fun insertAfterSelection(item: MissionItem) {
        _items.update { list ->
            val index = list.indexOfFirst { it.key == _selectedKey.value }
            if (index < 0) list + item else list.toMutableList().apply { add(index + 1, item) }
        }
        _selectedKey.value = item.key
    }

    fun select(key: Long?) {
        _selectedKey.value = key
    }

    fun move(key: Long, lat: Double, lon: Double) = updateItem(key) { it.copy(latitude = lat, longitude = lon) }

    fun updateItem(key: Long, transform: (MissionItem) -> MissionItem) {
        _items.update { list -> list.map { if (it.key == key) transform(it) else it } }
    }

    fun setCommand(key: Long, command: MissionCommand) = updateItem(key) { it.copy(commandId = command.id) }

    fun delete(key: Long) {
        val list = _items.value
        val index = list.indexOfFirst { it.key == key }
        _items.value = list.filterNot { it.key == key }
        _selectedKey.value = _items.value.getOrNull(index.coerceAtMost(_items.value.size - 1))?.key
    }

    fun moveUp(key: Long) = reorder(key, -1)
    fun moveDown(key: Long) = reorder(key, +1)

    private fun reorder(key: Long, delta: Int) {
        _items.update { list ->
            val i = list.indexOfFirst { it.key == key }
            val j = i + delta
            if (i < 0 || j !in list.indices) list
            else list.toMutableList().apply { add(j, removeAt(i)) }
        }
    }

    fun clearPlan() {
        _items.value = emptyList()
        _selectedKey.value = null
    }

    fun setDefaultAltitude(alt: Float) {
        _defaultAltitude.value = alt
    }

    /** Applies the default altitude to every item that uses one. */
    fun applyAltitudeToAll() {
        val alt = _defaultAltitude.value
        _items.update { list -> list.map { if (it.command?.hasPosition != false || it.command == MissionCommand.TAKEOFF) it.copy(altitude = alt) else it } }
    }

    fun setCruiseSpeed(speed: Float) {
        _cruiseSpeed.value = speed
    }

    // --- Vehicle -------------------------------------------------------------------

    fun readFromVehicle() {
        viewModelScope.launch {
            val result = missionManager.download() ?: return@launch
            _items.value = result.items
            _selectedKey.value = null
            if (result.homeLat != null && result.homeLon != null && !(result.homeLat == 0.0 && result.homeLon == 0.0)) {
                _plannedHome.value = result.homeLat to result.homeLon
            }
        }
    }

    fun writeToVehicle() {
        val state = telemetryRepository.droneState.value
        val home = when {
            state.hasHome -> state.homeLatitude to state.homeLongitude
            _plannedHome.value != null -> _plannedHome.value!!
            else -> _items.value.firstOrNull { it.isOnMap }?.let { it.latitude to it.longitude } ?: (0.0 to 0.0)
        }
        viewModelScope.launch { missionManager.upload(_items.value, home.first, home.second) }
    }

    fun clearOnVehicle() {
        viewModelScope.launch { missionManager.clear() }
    }

    /**
     * Starts the uploaded mission: switches to AUTO, then sends MISSION_START.
     * (ArduCopter needs to be armed; a mission starting on the ground needs a Takeoff item.)
     */
    fun startMission() {
        val type = telemetryRepository.details.value.mavType
        viewModelScope.launch {
            link.sendCommand(MavCmd.MAV_CMD_DO_SET_MODE, param1 = 1f, param2 = VehicleModeMapper.autoMode(type).toFloat())
            delay(700)
            link.sendCommand(MavCmd.MAV_CMD_MISSION_START)
        }
    }

    fun dismissTransferStatus() = missionManager.resetStatus()

    // --- Files (Mission Planner .waypoints) ----------------------------------------

    fun saveToFile(uri: Uri) {
        val state = telemetryRepository.droneState.value
        val home = when {
            state.hasHome -> state.homeLatitude to state.homeLongitude
            _plannedHome.value != null -> _plannedHome.value!!
            else -> _items.value.firstOrNull { it.isOnMap }?.let { it.latitude to it.longitude } ?: (0.0 to 0.0)
        }
        val text = WaypointFile.write(_items.value, home.first, home.second)
        viewModelScope.launch {
            _notice.value = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                        ?: error("Can't open the file")
                }
                "Mission saved"
            } catch (e: Exception) {
                "Couldn't save: ${e.message}"
            }
        }
    }

    fun loadFromFile(uri: Uri) {
        viewModelScope.launch {
            _notice.value = try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                        ?: error("Can't open the file")
                }
                val parsed = WaypointFile.parse(text)
                _items.value = parsed.items
                _selectedKey.value = null
                if (parsed.homeLat != null && parsed.homeLon != null) _plannedHome.value = parsed.homeLat to parsed.homeLon
                "Loaded ${parsed.items.size} items"
            } catch (e: Exception) {
                "Couldn't load: ${e.message}"
            }
        }
    }

    fun consumeNotice() {
        _notice.value = null
    }

    // --- Rally points ----------------------------------------------------------------

    private val _rallyPoints = MutableStateFlow<List<RallyPoint>>(emptyList())
    val rallyPoints: StateFlow<List<RallyPoint>> = _rallyPoints.asStateFlow()

    private val _selectedRally = MutableStateFlow<Long?>(null)
    val selectedRally: StateFlow<Long?> = _selectedRally.asStateFlow()

    fun addRally(lat: Double, lon: Double) {
        val point = RallyPoint(MissionItem.newKey(), lat, lon, _defaultAltitude.value)
        _rallyPoints.update { it + point }
        _selectedRally.value = point.key
    }

    /** Adds a rally point where the drone is now (e.g. a safe spot found while flying). */
    fun addRallyAtDrone(): Boolean {
        val s = telemetryRepository.droneState.value
        if (!s.isConnected || !s.hasPosition) return false
        addRally(s.latitude, s.longitude)
        return true
    }

    fun selectRally(key: Long?) {
        _selectedRally.value = key
    }

    fun moveRally(key: Long, lat: Double, lon: Double) =
        _rallyPoints.update { list -> list.map { if (it.key == key) it.copy(latitude = lat, longitude = lon) else it } }

    fun setRallyAltitude(key: Long, altitude: Float) =
        _rallyPoints.update { list -> list.map { if (it.key == key) it.copy(altitude = altitude.coerceIn(5f, 500f)) else it } }

    fun deleteRally(key: Long) {
        _rallyPoints.update { list -> list.filterNot { it.key == key } }
        if (_selectedRally.value == key) _selectedRally.value = null
    }

    fun readRallyFromVehicle() {
        viewModelScope.launch {
            val result = missionManager.download(MavMissionType.MAV_MISSION_TYPE_RALLY) ?: return@launch
            _rallyPoints.value = result.items
                .filter { !(it.latitude == 0.0 && it.longitude == 0.0) }
                .map { RallyPoint(it.key, it.latitude, it.longitude, it.altitude) }
            _selectedRally.value = null
        }
    }

    fun writeRallyToVehicle() {
        val items = _rallyPoints.value.map {
            MissionItem(
                key = it.key,
                commandId = CMD_NAV_RALLY_POINT,
                latitude = it.latitude,
                longitude = it.longitude,
                altitude = it.altitude,
                frame = MissionItem.FRAME_GLOBAL_RELATIVE_ALT
            )
        }
        viewModelScope.launch { missionManager.upload(items, 0.0, 0.0, MavMissionType.MAV_MISSION_TYPE_RALLY) }
    }

    fun clearRallyOnVehicle() {
        viewModelScope.launch { missionManager.clear(MavMissionType.MAV_MISSION_TYPE_RALLY) }
    }

    // --- Terrain profile -------------------------------------------------------------

    /** Minimum height above ground the pilot wants while cruising (m). */
    private val _safetyMargin = MutableStateFlow(15f)
    val safetyMargin: StateFlow<Float> = _safetyMargin.asStateFlow()

    fun setSafetyMargin(m: Float) {
        _safetyMargin.value = m.coerceIn(0f, 100f)
    }

    private val _terrain = MutableStateFlow<TerrainState>(TerrainState.Empty)
    val terrain: StateFlow<TerrainState> = _terrain.asStateFlow()

    /** Home used for the profile: the vehicle's home, else the planned one. */
    private val profileHome = combine(
        telemetryRepository.droneState
            .map { if (it.isConnected && it.hasHome) it.homeLatitude to it.homeLongitude else null }
            .distinctUntilChanged(),
        _plannedHome
    ) { live, planned -> live ?: planned }

    init {
        // Recompute shortly after the plan settles; a newer plan cancels the running job
        viewModelScope.launch {
            combine(_items, profileHome, _safetyMargin) { items, home, margin -> Triple(items, home, margin) }
                .debounce(400)
                .collectLatest { (items, home, margin) -> _terrain.value = computeTerrain(items, home, margin.toDouble()) }
        }
    }

    // --- Terrain auto-fix ------------------------------------------------------------

    private val _autoFixing = MutableStateFlow(false)
    val autoFixing: StateFlow<Boolean> = _autoFixing.asStateFlow()

    /** Summary of the last auto-fix (shown with an Undo button). */
    private val _autoFixResult = MutableStateFlow<AutoFixOutcome?>(null)
    val autoFixResult: StateFlow<AutoFixOutcome?> = _autoFixResult.asStateFlow()

    private var undoItems: List<MissionItem>? = null
    private var fixedItems: List<MissionItem>? = null

    init {
        // Any edit after an auto-fix makes its Undo stale
        viewModelScope.launch {
            _items.collect { current ->
                if (fixedItems != null && current !== fixedItems) {
                    undoItems = null
                    fixedItems = null
                    _autoFixResult.value = null
                }
            }
        }
    }

    /**
     * Makes the mission clear the terrain by at least the safety margin.
     * [AutoFixMode.RAISE] raises existing waypoints; [AutoFixMode.FOLLOW] adds waypoints so the
     * drone keeps about [targetAgl] above the ground. Both finish with raise passes until every
     * cruise point clears the margin, then verify the result.
     */
    fun autoFix(mode: AutoFixMode, targetAgl: Float) {
        if (_autoFixing.value) return
        viewModelScope.launch {
            _autoFixing.value = true
            try {
                _autoFixResult.value = runAutoFix(mode, targetAgl.toDouble())
            } finally {
                _autoFixing.value = false
            }
        }
    }

    fun undoAutoFix() {
        val previous = undoItems ?: return
        undoItems = null
        fixedItems = null
        _autoFixResult.value = null
        _items.value = previous
    }

    fun dismissAutoFixResult() {
        _autoFixResult.value = null
    }

    private data class GroundedPath(
        val nodes: List<com.decouvertes.decoviews.terrain.PathNode>,
        val samples: List<TerrainPath.RawSample>,
        val ground: List<Double>
    )

    /** Path samples for [list] plus the ground height (relative to home ground) under each. */
    private suspend fun groundedPath(list: List<MissionItem>, home: Pair<Double, Double>?, homeElevation: Double): GroundedPath? {
        val nodes = TerrainPath.build(list, home?.first, home?.second, homeElevation)
        val (samples, _) = TerrainPath.sample(nodes)
        if (samples.isEmpty()) return null
        val elevations = terrainTiles.elevations(samples.map { it.lat to it.lon })
        if (elevations.count { it == null } > elevations.size / 5) return null
        var last = homeElevation
        val ground = elevations.map { e -> ((e ?: last).also { last = it }) - homeElevation }
        return GroundedPath(nodes, samples, ground)
    }

    private suspend fun runAutoFix(mode: AutoFixMode, targetAgl: Double): AutoFixOutcome {
        val original = _items.value
        val first = original.firstOrNull { it.isOnMap }
            ?: return AutoFixOutcome("Add waypoints first.", success = false, canUndo = false)
        val home = profileHome.first()
        val start = home ?: (first.latitude to first.longitude)
        val homeElevation = terrainTiles.elevations(listOf(start)).first()
            ?: return AutoFixOutcome(TERRAIN_UNAVAILABLE, success = false, canUndo = false)
        val margin = _safetyMargin.value.toDouble()

        var list = original
        var inserted = 0
        if (mode == AutoFixMode.FOLLOW) {
            val path = groundedPath(list, home, homeElevation)
                ?: return AutoFixOutcome(TERRAIN_UNAVAILABLE, success = false, canUndo = false)
            val follow = TerrainFixer.followTerrain(
                list, path.nodes, path.samples, path.ground,
                targetAgl = max(targetAgl, margin),
                homeElevationAmsl = homeElevation
            )
            list = follow.items
            inserted = follow.inserted
        }

        // Raise until nothing is short of the margin (each pass only ever raises)
        var maxRaise = 0.0
        var verified: GroundedPath? = null
        for (pass in 0 until 12) {
            val path = groundedPath(list, home, homeElevation)
                ?: return AutoFixOutcome(TERRAIN_UNAVAILABLE, success = false, canUndo = false)
            val raise = TerrainFixer.raiseWaypoints(list, path.nodes, path.samples, path.ground, margin, homeElevation)
            if (raise.raisedCount == 0) {
                verified = path
                break
            }
            list = raise.items
            maxRaise = max(maxRaise, raise.maxRaise)
        }
        val check = verified
            ?: return AutoFixOutcome("Couldn't fully fix the terrain clearance. Check the red sections by hand.", success = false, canUndo = false)

        val cruise = check.samples.indices.filter { check.samples[it].cruising }
        val minClearance = cruise.minOfOrNull { check.samples[it].height - check.ground[it] }
        val maxAgl = cruise.maxOfOrNull { check.samples[it].height - check.ground[it] } ?: 0.0
        val originalByKey = original.associateBy { it.key }
        val raisedCount = list.count { item -> originalByKey[item.key]?.let { it.altitude != item.altitude } == true }

        if (inserted == 0 && raisedCount == 0) {
            return AutoFixOutcome(
                "No changes needed: the path already stays at least ${margin.roundToInt()} m above the ground.",
                success = true, canUndo = false
            )
        }

        undoItems = original
        fixedItems = list
        _items.value = list

        val summary = buildString {
            if (inserted > 0) append("Added $inserted terrain-following waypoints. ")
            if (raisedCount > 0) {
                append("Raised $raisedCount waypoint${if (raisedCount == 1) "" else "s"}")
                if (mode == AutoFixMode.RAISE) append(" (up to +${maxRaise.roundToInt()} m)")
                append(". ")
            }
            minClearance?.let { append("Minimum clearance now ${it.roundToInt()} m.") }
            if (maxAgl > LEGAL_HEIGHT_M) {
                append(" Highest point is ${maxAgl.roundToInt()} m above the ground: check your local height limit (often $LEGAL_HEIGHT_M m).")
            }
        }
        return AutoFixOutcome(summary, success = true, canUndo = true, overHeightLimit = maxAgl > LEGAL_HEIGHT_M)
    }

    fun retryTerrain() {
        viewModelScope.launch {
            val home = profileHome.first()
            _terrain.value = computeTerrain(_items.value, home, _safetyMargin.value.toDouble())
        }
    }

    private suspend fun computeTerrain(items: List<MissionItem>, home: Pair<Double, Double>?, margin: Double): TerrainState {
        val first = items.firstOrNull { it.isOnMap } ?: return TerrainState.Empty
        // Keep showing the previous graph while updating (no flicker when editing)
        if (_terrain.value !is TerrainState.Ready) _terrain.value = TerrainState.Loading
        val start = home ?: (first.latitude to first.longitude)

        val homeElevation = terrainTiles.elevations(listOf(start)).first()
            ?: return TerrainState.Unavailable
        val nodes = TerrainPath.build(items, home?.first, home?.second, homeElevation)
        val (raw, marks) = TerrainPath.sample(nodes)
        if ((raw.lastOrNull()?.distance ?: 0.0) > MAX_PROFILE_DISTANCE_M) return TerrainState.TooLong
        val elevations = terrainTiles.elevations(raw.map { it.lat to it.lon })

        // Tolerate a few missing points (fill from neighbours); give up if much is missing
        if (elevations.count { it == null } > elevations.size / 5) return TerrainState.Unavailable
        var last = homeElevation
        val filled = elevations.map { e -> (e ?: last).also { last = it } }

        val samples = raw.mapIndexed { i, r ->
            TerrainProfile.Sample(
                distance = r.distance,
                lat = r.lat,
                lon = r.lon,
                terrain = filled[i] - homeElevation,
                plan = r.height,
                cruising = r.cruising
            )
        }
        return TerrainState.Ready(TerrainProfile(samples, marks, homeElevation, margin))
    }
}

/** Terrain profile status for the Mission tab. */
sealed interface TerrainState {
    /** No positioned items yet. */
    data object Empty : TerrainState
    data object Loading : TerrainState
    /** Terrain data couldn't be downloaded (offline and not cached). */
    data object Unavailable : TerrainState
    data class Ready(val profile: TerrainProfile) : TerrainState
    /** Path longer than [MAX_PROFILE_DISTANCE_M]: not a realistic drone mission. */
    data object TooLong : TerrainState
}

const val MAX_PROFILE_DISTANCE_M = 100_000.0

/** Common legal ceiling for drones (metres above ground) used for the auto-fix warning. */
const val LEGAL_HEIGHT_M = 120

private const val TERRAIN_UNAVAILABLE =
    "Terrain data unavailable. Connect to the internet once to download it for this area."

enum class AutoFixMode { RAISE, FOLLOW }

/** Result of an auto-fix, shown under the terrain graph. */
data class AutoFixOutcome(
    val message: String,
    val success: Boolean,
    val canUndo: Boolean,
    val overHeightLimit: Boolean = false
)
