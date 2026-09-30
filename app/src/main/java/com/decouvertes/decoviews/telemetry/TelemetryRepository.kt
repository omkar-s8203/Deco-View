package com.decouvertes.decoviews.telemetry

import com.decouvertes.decoviews.model.DroneState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TelemetryRepository @Inject constructor() {
    private val _droneState = MutableStateFlow(DroneState())
    val droneState: StateFlow<DroneState> = _droneState.asStateFlow()

    fun updateConnectionStatus(isConnected: Boolean) {
        _droneState.update { it.copy(isConnected = isConnected) }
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

    fun updateVfrHud(altitude: Float, groundSpeed: Float) {
        _droneState.update { 
            it.copy(altitude = altitude, groundSpeed = groundSpeed)
        }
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