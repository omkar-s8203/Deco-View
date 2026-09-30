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
        17 to "BRAKE",
        18 to "THROW",
        21 to "SMART_RTL",
        22 to "FLOWHOLD",
        23 to "FOLLOW",
        24 to "ZIGZAG"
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
        13 to "TAKEOFF",
        15 to "GUIDED",
        16 to "INITIALISING",
        17 to "QSTABILIZE",
        18 to "QHOVER",
        19 to "QLOITER",
        20 to "QLAND",
        21 to "QRTL"
    )

    private val roverModes = mapOf(
        0 to "MANUAL",
        1 to "ACRO",
        3 to "STEERING",
        4 to "HOLD",
        5 to "LOITER",
        6 to "FOLLOW",
        7 to "SIMPLE",
        10 to "AUTO",
        11 to "RTL",
        12 to "SMART_RTL",
        15 to "GUIDED"
    )

    // MAV_TYPE values flown by each ArduPilot firmware
    private val copterTypes = setOf(2, 3, 4, 13, 14, 15, 29)      // quad, coax, heli, hexa, octo, tri, dodeca
    private val planeTypes = setOf(1, 16, 19, 20, 21, 22, 23, 24, 25) // fixed wing, flapping wing, VTOLs
    private val roverTypes = setOf(10, 11)                          // ground rover, boat

    private fun modesFor(droneType: Int): Map<Int, String>? = when (droneType) {
        in copterTypes -> copterModes
        in planeTypes -> planeModes
        in roverTypes -> roverModes
        else -> null
    }

    fun getModeName(modeId: Int, droneType: Int): String =
        modesFor(droneType)?.get(modeId) ?: "MODE_$modeId"

    /**
     * Modes the pilot can select for this vehicle type, as (custom mode id, name).
     * Falls back to copter modes when the type is not known yet.
     */
    fun selectableModes(droneType: Int?): List<Pair<Int, String>> {
        val modes = droneType?.let { modesFor(it) } ?: copterModes
        return modes.filterValues { it != "INITIALISING" }.toList()
    }

    fun isCopter(droneType: Int?): Boolean = droneType == null || droneType in copterTypes

    /** Custom mode number of AUTO (mission) mode for this vehicle type. */
    fun autoMode(droneType: Int?): Int =
        if (droneType != null && (droneType in planeTypes || droneType in roverTypes)) 10 else 3 // 3 = ArduCopter AUTO
}
