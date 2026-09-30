package com.decouvertes.decoviews.ui.mission

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.MissionTransfer
import com.decouvertes.decoviews.model.WaypointFile
import com.decouvertes.decoviews.telemetry.BluetoothMavlinkManager
import com.decouvertes.decoviews.telemetry.MissionManager
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import com.decouvertes.decoviews.telemetry.VehicleModeMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.dronefleet.mavlink.common.MavCmd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Editable mission plan plus transfers to/from the vehicle and .waypoints files. */
@HiltViewModel
class MissionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val missionManager: MissionManager,
    private val telemetryRepository: TelemetryRepository,
    private val link: BluetoothMavlinkManager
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
}
