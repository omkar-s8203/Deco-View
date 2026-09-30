package com.decouvertes.decoviews.telemetry

import com.decouvertes.decoviews.model.CalibrationState
import com.decouvertes.decoviews.model.CommandResult
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.VehicleDetails
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TelemetryRepository @Inject constructor() {
    private val _droneState = MutableStateFlow(DroneState())
    val droneState: StateFlow<DroneState> = _droneState.asStateFlow()

    private val _details = MutableStateFlow(VehicleDetails())
    /** Detailed diagnostics for the Vehicle Data screen. */
    val details: StateFlow<VehicleDetails> = _details.asStateFlow()

    fun updateDetails(transform: (VehicleDetails) -> VehicleDetails) {
        _details.update(transform)
    }

    private val _calibration = MutableStateFlow(CalibrationState())
    val calibration: StateFlow<CalibrationState> = _calibration.asStateFlow()

    fun updateCalibration(transform: (CalibrationState) -> CalibrationState) {
        _calibration.update(transform)
    }

    private val _commandResults = MutableSharedFlow<CommandResult>(extraBufferCapacity = 16)
    /** Autopilot acknowledgements for commands sent from the app. */
    val commandResults: SharedFlow<CommandResult> = _commandResults.asSharedFlow()

    fun reportCommandResult(result: CommandResult) {
        _commandResults.tryEmit(result)
    }

    private val _missionMessages = MutableSharedFlow<Any>(extraBufferCapacity = 64)
    /** Mission protocol messages (MISSION_COUNT / REQUEST / ITEM / ACK) for [MissionManager]. */
    val missionMessages: SharedFlow<Any> = _missionMessages.asSharedFlow()

    fun reportMissionMessage(payload: Any) {
        _missionMessages.tryEmit(payload)
    }

    fun updateConnectionStatus(isConnected: Boolean) {
        // A heartbeat belongs to one connection; wait for a fresh one after (re)connecting
        _droneState.update { it.copy(isConnected = isConnected, hasHeartbeat = false) }
    }

    fun updateHeartbeat(isArmed: Boolean, flightMode: String) {
        _droneState.update { 
            it.copy(hasHeartbeat = true, isArmed = isArmed, flightMode = flightMode)
        }
    }

    fun updateBattery(voltage: Float, percent: Int) {
        _droneState.update { 
            it.copy(batteryVoltage = voltage, batteryRemainingPercent = percent) 
        }
    }

    fun updateVfrHud(altitude: Float, groundSpeed: Float, heading: Int, throttle: Int, climbRate: Float) {
        _droneState.update {
            it.copy(
                // Prefer height above home from GLOBAL_POSITION_INT once it arrives
                altitude = if (it.hasPosition) it.altitude else altitude,
                groundSpeed = groundSpeed,
                heading = heading,
                throttle = throttle,
                climbRate = climbRate
            )
        }
    }

    fun updateGlobalPosition(latitude: Double, longitude: Double, relativeAltitude: Float) {
        _droneState.update {
            it.copy(hasPosition = true, latitude = latitude, longitude = longitude, altitude = relativeAltitude)
        }
    }

    fun updateHome(latitude: Double, longitude: Double) {
        _droneState.update { it.copy(hasHome = true, homeLatitude = latitude, homeLongitude = longitude) }
    }

    fun updateGps(satCount: Int, fixType: Int) {
        _droneState.update { 
            it.copy(satelliteCount = satCount, gpsFixType = fixType)
        }
    }

    fun updateSignal(rssi: Int) {
        _droneState.update { it.copy(rssi = rssi) }
    }

    fun updateAttitude(pitch: Float, roll: Float) {
        _droneState.update { it.copy(pitch = pitch, roll = roll) }
    }

    fun updateVibration(vibe: Float) {
        _droneState.update { it.copy(vibrationLevel = vibe) }
    }
}