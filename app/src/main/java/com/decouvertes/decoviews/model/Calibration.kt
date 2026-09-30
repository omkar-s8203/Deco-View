package com.decouvertes.decoviews.model

import androidx.compose.runtime.Immutable

/** Live state of calibrations driven by the autopilot. */
@Immutable
data class CalibrationState(
    /** Onboard compass calibration progress, keyed by compass id. */
    val compass: Map<Int, CompassCalProgress> = emptyMap(),
    /**
     * Accelerometer calibration position the autopilot is waiting for (1..6, see
     * [ACCEL_CAL_POSITIONS]), [ACCEL_CAL_SUCCESS], [ACCEL_CAL_FAILED], or null when idle.
     */
    val accelPosition: Int? = null
)

@Immutable
data class CompassCalProgress(
    val percent: Int,
    val status: Int,          // MAG_CAL_STATUS
    val fitness: Float? = null
) {
    val finished get() = status >= MAG_CAL_SUCCESS
    val succeeded get() = status == MAG_CAL_SUCCESS
}

/** Autopilot reply to a command we sent (COMMAND_ACK). */
@Immutable
data class CommandResult(
    val commandId: Int,
    val result: Int,
    val timeMs: Long = System.currentTimeMillis()
) {
    val accepted get() = result == 0
    val inProgress get() = result == 5
    val resultLabel get() = when (result) {
        0 -> "Accepted"
        1 -> "Temporarily rejected"
        2 -> "Denied"
        3 -> "Not supported"
        4 -> "Failed"
        5 -> "In progress"
        6 -> "Cancelled"
        else -> "Result $result"
    }
}

const val MAG_CAL_SUCCESS = 4

const val ACCEL_CAL_SUCCESS = 16_777_215
const val ACCEL_CAL_FAILED = 16_777_216

/** ACCELCAL_VEHICLE_POS values and what the pilot should do for each. */
val ACCEL_CAL_POSITIONS: Map<Int, String> = mapOf(
    1 to "Place the vehicle LEVEL",
    2 to "Place the vehicle on its LEFT side",
    3 to "Place the vehicle on its RIGHT side",
    4 to "Place the vehicle NOSE DOWN",
    5 to "Place the vehicle NOSE UP",
    6 to "Place the vehicle on its BACK (upside down)"
)
