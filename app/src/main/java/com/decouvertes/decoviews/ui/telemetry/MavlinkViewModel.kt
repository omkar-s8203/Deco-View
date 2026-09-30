package com.decouvertes.decoviews.ui.telemetry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.alerts.VoiceAlerts
import com.decouvertes.decoviews.model.CalibrationState
import com.decouvertes.decoviews.model.CommandResult
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.VehicleDetails
import com.decouvertes.decoviews.telemetry.BluetoothMavlinkManager
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import io.dronefleet.mavlink.common.MavCmd
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MavlinkViewModel @Inject constructor(
    private val bluetoothMavlinkManager: BluetoothMavlinkManager,
    private val telemetryRepository: TelemetryRepository,
    private val voiceAlerts: VoiceAlerts
) : ViewModel() {

    /** Spoken alerts on/off (saved), and whether the phone can speak at all. */
    val voiceAlertsEnabled: StateFlow<Boolean> = voiceAlerts.enabled
    val voiceAlertsAvailable: StateFlow<Boolean> = voiceAlerts.available

    fun setVoiceAlerts(on: Boolean) = voiceAlerts.setEnabled(on)

    val droneState: StateFlow<DroneState> = telemetryRepository.droneState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DroneState())

    val details: StateFlow<VehicleDetails> = telemetryRepository.details
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VehicleDetails())

    val calibration: StateFlow<CalibrationState> = telemetryRepository.calibration

    /** COMMAND_ACK replies from the autopilot. */
    val commandResults: SharedFlow<CommandResult> = telemetryRepository.commandResults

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
     *
     * With [force] = false the autopilot runs its pre-arm safety checks and refuses to
     * arm if any fail (the reason is reported in the autopilot messages).
     */
    fun arm(arm: Boolean, force: Boolean = true) {
        Timber.i("DECOVIEW: Sending ARDUPILOT ARM command: $arm (force=$force)")
        bluetoothMavlinkManager.sendCommand(
            MavCmd.MAV_CMD_COMPONENT_ARM_DISARM,
            param1 = if (arm) 1f else 0f,
            param2 = if (force) 21196f else 0f // ArduPilot "Force" magic number
        )
    }

    /** Immediately stops the motors, even in flight. The vehicle will fall. */
    fun emergencyStop() {
        Timber.w("DECOVIEW: EMERGENCY MOTOR STOP")
        arm(arm = false, force = true)
    }

    /** Switches to an autopilot flight mode by its custom mode number. */
    fun setMode(customMode: Int) {
        Timber.i("DECOVIEW: Setting mode $customMode")
        // MAV_CMD_DO_SET_MODE: param1 = MAV_MODE_FLAG_CUSTOM_MODE_ENABLED, param2 = custom mode
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_DO_SET_MODE, param1 = 1f, param2 = customMode.toFloat())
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
            // 1. Force mode to LOITER (ArduCopter custom mode 5)
            setMode(5)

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

    // --- Mission ---------------------------------------------------------------

    fun startMission() = bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_MISSION_START)

    /** Pauses (false) or continues (true) the current mission / guided movement. */
    fun pauseMission(resume: Boolean) =
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_DO_PAUSE_CONTINUE, param1 = if (resume) 1f else 0f)

    /** Makes the vehicle's current position the new home (RTL) point. */
    fun setHomeHere() = bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_DO_SET_HOME, param1 = 1f)

    // --- Motor test ------------------------------------------------------------

    /**
     * Spins motors for [durationS] seconds at [throttlePercent]. [motor] is 1-based
     * (1 = motor A); [count] > 1 tests that many motors in sequence starting at [motor].
     * Only accepted while disarmed.
     */
    fun motorTest(motor: Int, throttlePercent: Float, durationS: Float, count: Int = 1) {
        Timber.i("DECOVIEW: Motor test motor=$motor thr=$throttlePercent% t=${durationS}s count=$count")
        bluetoothMavlinkManager.sendCommand(
            MavCmd.MAV_CMD_DO_MOTOR_TEST,
            param1 = motor.toFloat(),
            param2 = 0f, // MOTOR_TEST_THROTTLE_PERCENT
            param3 = throttlePercent,
            param4 = durationS,
            param5 = count.toFloat(),
            param6 = 0f  // MOTOR_TEST_ORDER_DEFAULT
        )
    }

    fun stopMotorTest() = motorTest(motor = 1, throttlePercent = 0f, durationS = 0f)

    // --- Calibration -----------------------------------------------------------
    // MAV_CMD_PREFLIGHT_CALIBRATION: p1 gyro, p3 baro, p5 accel (1 = full, 2 = level, 4 = simple)

    fun calibrateGyro() = preflightCalibration(gyro = 1f)
    fun calibrateLevel() = preflightCalibration(accel = 2f)
    fun calibrateAccelSimple() = preflightCalibration(accel = 4f)
    fun calibrateBaro() = preflightCalibration(baro = 1f)

    /** Starts the 6-position accelerometer calibration; the autopilot then asks for each position. */
    fun startAccelCalibration() {
        telemetryRepository.updateCalibration { it.copy(accelPosition = null) }
        preflightCalibration(accel = 1f)
    }

    /** Confirms the vehicle is in the [position] the autopilot asked for. */
    fun confirmAccelPosition(position: Int) =
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_ACCELCAL_VEHICLE_POS, param1 = position.toFloat())

    fun resetAccelCalibration() = telemetryRepository.updateCalibration { it.copy(accelPosition = null) }

    /** Starts onboard calibration of all compasses, retrying on failure and saving automatically. */
    fun startCompassCalibration() {
        telemetryRepository.updateCalibration { it.copy(compass = emptyMap()) }
        bluetoothMavlinkManager.sendCommand(
            MavCmd.MAV_CMD_DO_START_MAG_CAL,
            param1 = 0f, // all compasses
            param2 = 1f, // retry on failure
            param3 = 1f, // autosave
            param4 = 0f, // no delay
            param5 = 0f  // no autoreboot
        )
    }

    fun cancelCompassCalibration() {
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_DO_CANCEL_MAG_CAL, param1 = 0f)
        telemetryRepository.updateCalibration { it.copy(compass = emptyMap()) }
    }

    private fun preflightCalibration(gyro: Float = 0f, baro: Float = 0f, accel: Float = 0f) {
        Timber.i("DECOVIEW: Preflight calibration gyro=$gyro baro=$baro accel=$accel")
        bluetoothMavlinkManager.sendCommand(
            MavCmd.MAV_CMD_PREFLIGHT_CALIBRATION,
            param1 = gyro,
            param3 = baro,
            param5 = accel
        )
    }

    // --- System ----------------------------------------------------------------

    /** Reboots the autopilot. Only accepted while disarmed; the link drops briefly. */
    fun rebootAutopilot() =
        bluetoothMavlinkManager.sendCommand(MavCmd.MAV_CMD_PREFLIGHT_REBOOT_SHUTDOWN, param1 = 1f)

    override fun onCleared() {
        super.onCleared()
        bluetoothMavlinkManager.disconnect()
    }
}
