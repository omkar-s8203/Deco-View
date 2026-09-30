package com.decouvertes.decoviews.ui.telemetry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.VehicleDetails
import com.decouvertes.decoviews.telemetry.BluetoothMavlinkManager
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import io.dronefleet.mavlink.common.MavCmd
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MavlinkViewModel @Inject constructor(
    private val bluetoothMavlinkManager: BluetoothMavlinkManager,
    telemetryRepository: TelemetryRepository
) : ViewModel() {

    val droneState: StateFlow<DroneState> = telemetryRepository.droneState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DroneState())

    val details: StateFlow<VehicleDetails> = telemetryRepository.details
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VehicleDetails())

    fun connect() {
        bluetoothMavlinkManager.connect()
    }

    fun disconnect() {
        bluetoothMavlinkManager.disconnect()
    }

    /**
     * ARDUPILOT ARM COMMAND
     * Param 1: 1.0 (Arm) or 0.0 (Disarm)
     * Param 2: 21196.0 (Force Arm/Disarm - Often required by ArduPilot)
     */
    fun arm(arm: Boolean) {
        Timber.i("DECOVIEW: Sending ARDUPILOT ARM command: $arm")
        bluetoothMavlinkManager.sendCommand(
            MavCmd.MAV_CMD_COMPONENT_ARM_DISARM,
            param1 = if (arm) 1f else 0f,
            param2 = 21196f // ArduPilot "Force" magic number
        )
    }

    /**
     * ARDUPILOT AUTOMATED TAKEOFF SEQUENCE
     * 1. Switch mode to LOITER (Mode 5)
     * 2. Delay for stability
     * 3. Send NAV_TAKEOFF
     */
    fun takeoff(altitude: Float = 2f) {
        Timber.i("DECOVIEW: Initiating ArduPilot Takeoff Sequence...")
        viewModelScope.launch {
            // 1. Force mode to LOITER (ArduPilot Mode 5)
            // Using MAV_CMD_DO_SET_MODE (176)
            // Param 1 = 1.0 (Custom Mode)
            // Param 3 = 5.0 (LOITER index for ArduCopter)
            bluetoothMavlinkManager.sendCommand(
                MavCmd.MAV_CMD_DO_SET_MODE,
                param1 = 1f,
                param3 = 5f
            )

            delay(1200) // Longer delay to ensure mode change settles

            // 2. Send Takeoff Command
            bluetoothMavlinkManager.sendCommand(
                MavCmd.MAV_CMD_NAV_TAKEOFF,
                param7 = altitude
            )
            Timber.d("DECOVIEW: NAV_TAKEOFF sent.")
        }
    }

    fun land() {
        Timber.i("DECOVIEW: Sending LAND command...")
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_NAV_LAND)
    }

    fun rtl() {
        Timber.i("DECOVIEW: Sending RTL command...")
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_NAV_RETURN_TO_LAUNCH)
    }

    override fun onCleared() {
        super.onCleared()
        bluetoothMavlinkManager.disconnect()
    }
}
