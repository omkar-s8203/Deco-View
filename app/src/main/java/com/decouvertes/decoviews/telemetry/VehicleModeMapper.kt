package com.decouvertes.decoviews.telemetry

/**
 * Professional Flight Mode Mapper for ArduPilot Firmware.
 * Matched with internal mapping logic.
 */
object VehicleModeMapper {

    private val copterModes = mapOf(
        0 to "STABILIZE",
        1 to "ACRO",
        2 to "ALT_HOLD",
        3 to "AUTO",
        4 to "GUIDED",
        5 to "LOITER",
        6 to "RTL",
        7 to "CIRCLE",
        9 to "LAND",
        11 to "DRIFT",
        13 to "SPORT",
        14 to "FLIP",
        15 to "AUTOTUNE",
        16 to "POSHOLD",
        17 to "BRAKE"
    )

    private val planeModes = mapOf(
        0 to "MANUAL",
        1 to "CIRCLE",
        2 to "STABILIZE",
        3 to "TRAINING",
        4 to "ACRO",
        5 to "FBW_A",
        6 to "FBW_B",
        7 to "CRUISE",
        8 to "AUTOTUNE",
        10 to "AUTO",
        11 to "RTL",
        12 to "LOITER",
        15 to "GUIDED",
        16 to "INITIALISING",
        17 to "QSTABILIZE",
        18 to "QHOVER",
        19 to "QLOITER",
        20 to "QLAND",
        21 to "QRTL"
    )

    fun getModeName(modeId: Int, droneType: Int): String {
        return when (droneType) {
            2 -> copterModes[modeId] ?: "COPTER_$modeId"
            1 -> planeModes[modeId] ?: "PLANE_$modeId"
            10 -> "ROVER_$modeId"
            else -> "MODE_$modeId"
        }
    }
}
