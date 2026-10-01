package com.decouvertes.decoviews.model

import androidx.compose.runtime.Immutable
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mission commands offered in the planner (MAV_CMD ids). Items downloaded from the
 * vehicle with other commands are kept as-is and shown by their number.
 */
enum class MissionCommand(
    val id: Int,
    val label: String,
    /** Whether the item uses a map position. */
    val hasPosition: Boolean,
    /** Meaning of param1 in this planner (null = not edited here). */
    val param1Label: String? = null,
    val param2Label: String? = null
) {
    WAYPOINT(16, "Waypoint", true, param1Label = "Hold (s)"),
    SPLINE_WAYPOINT(82, "Spline waypoint", true, param1Label = "Hold (s)"),
    TAKEOFF(22, "Takeoff", false),
    LOITER_TIME(19, "Loiter (time)", true, param1Label = "Time (s)"),
    LOITER_TURNS(18, "Loiter (turns)", true, param1Label = "Turns"),
    LOITER_UNLIM(17, "Loiter forever", true),
    LAND(21, "Land", true),
    RETURN_TO_LAUNCH(20, "Return to launch", false),
    CHANGE_SPEED(178, "Change speed", false, param2Label = "Speed (m/s)"),
    DELAY(93, "Delay", false, param1Label = "Delay (s)");

    companion object {
        fun fromId(id: Int): MissionCommand? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One mission item as the planner edits it. Altitude is relative to home.
 * [commandId] is the raw MAV_CMD so unknown downloaded items survive a round trip.
 */
@Immutable
data class MissionItem(
    val key: Long,
    val commandId: Int,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Float = 0f,
    val param1: Float = 0f,
    val param2: Float = 0f,
    val param3: Float = 0f,
    val param4: Float = 0f,
    val frame: Int = FRAME_GLOBAL_RELATIVE_ALT
) {
    val command: MissionCommand? get() = MissionCommand.fromId(commandId)
    val label: String get() = command?.label ?: "Command $commandId"

    /** True when the item is drawn on the map (has a real position). */
    val isOnMap: Boolean
        get() = (command?.hasPosition ?: true) && !(latitude == 0.0 && longitude == 0.0)

    companion object {
        const val FRAME_GLOBAL = 0
        const val FRAME_GLOBAL_RELATIVE_ALT = 3
        const val FRAME_GLOBAL_RELATIVE_ALT_INT = 6

        private val nextKey = AtomicLong(System.nanoTime())
        fun newKey(): Long = nextKey.incrementAndGet()
    }
}

/**
 * ArduPilot rally point: an alternative place for RTL (and failsafes) to fly to.
 * RTL goes to the closest rally point, or home if that is closer (RALLY_INCL_HOME).
 * Altitude is relative to home.
 */
@Immutable
data class RallyPoint(
    val key: Long,
    val latitude: Double,
    val longitude: Double,
    val altitude: Float
)

/** MAV_CMD_NAV_RALLY_POINT, used for rally items in the mission protocol. */
const val CMD_NAV_RALLY_POINT = 5100

/** Progress of a mission upload/download with the vehicle. */
sealed interface MissionTransfer {
    data object Idle : MissionTransfer
    data class InProgress(val label: String, val done: Int, val total: Int) : MissionTransfer
    data class Finished(val message: String) : MissionTransfer
    data class Failed(val message: String) : MissionTransfer
}

/** Summary shown under the plan. */
data class MissionStats(val distanceM: Double, val maxAltitudeM: Float, val waypoints: Int) {
    fun durationS(speedMs: Float): Int = if (speedMs <= 0f) 0 else (distanceM / speedMs).toInt()
}

object MissionMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Flight path length from home (if known) through every positioned item. */
    fun stats(items: List<MissionItem>, homeLat: Double?, homeLon: Double?): MissionStats {
        var total = 0.0
        var prevLat = homeLat
        var prevLon = homeLon
        for (item in items.filter { it.isOnMap }) {
            if (prevLat != null && prevLon != null) total += distance(prevLat, prevLon, item.latitude, item.longitude)
            prevLat = item.latitude
            prevLon = item.longitude
        }
        return MissionStats(
            distanceM = total,
            maxAltitudeM = items.maxOfOrNull { it.altitude } ?: 0f,
            waypoints = items.count { it.isOnMap }
        )
    }
}

/**
 * Reads and writes the "QGC WPL 110" text format used by Mission Planner and
 * QGroundControl (.waypoints files). Line 0 is the home position.
 */
object WaypointFile {
    private const val HEADER = "QGC WPL 110"

    fun write(items: List<MissionItem>, homeLat: Double, homeLon: Double, homeAlt: Float = 0f): String = buildString {
        appendLine(HEADER)
        appendLine(row(0, 1, MissionItem.FRAME_GLOBAL, 16, 0f, 0f, 0f, 0f, homeLat, homeLon, homeAlt))
        items.forEachIndexed { i, it ->
            appendLine(row(i + 1, 0, it.frame, it.commandId, it.param1, it.param2, it.param3, it.param4, it.latitude, it.longitude, it.altitude))
        }
    }

    private fun row(seq: Int, current: Int, frame: Int, cmd: Int, p1: Float, p2: Float, p3: Float, p4: Float, lat: Double, lon: Double, alt: Float) =
        String.format(
            Locale.US, "%d\t%d\t%d\t%d\t%.8f\t%.8f\t%.8f\t%.8f\t%.8f\t%.8f\t%.6f\t1",
            seq, current, frame, cmd, p1, p2, p3, p4, lat, lon, alt
        )

    /** Parsed file: optional home plus the mission items (home excluded). */
    data class Parsed(val homeLat: Double?, val homeLon: Double?, val items: List<MissionItem>)

    fun parse(text: String): Parsed {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        require(lines.isNotEmpty() && lines[0].startsWith("QGC WPL")) { "Not a .waypoints file (missing QGC WPL header)" }
        var homeLat: Double? = null
        var homeLon: Double? = null
        val items = mutableListOf<MissionItem>()
        for (line in lines.drop(1)) {
            val f = line.split(Regex("\\s+"))
            require(f.size >= 12) { "Bad line: $line" }
            val seq = f[0].toInt()
            val lat = f[8].toDouble()
            val lon = f[9].toDouble()
            if (seq == 0) {
                homeLat = lat
                homeLon = lon
                continue
            }
            items += MissionItem(
                key = MissionItem.newKey(),
                commandId = f[3].toInt(),
                latitude = lat,
                longitude = lon,
                altitude = f[10].toFloat(),
                param1 = f[4].toFloat(),
                param2 = f[5].toFloat(),
                param3 = f[6].toFloat(),
                param4 = f[7].toFloat(),
                frame = f[2].toInt()
            )
        }
        return Parsed(homeLat, homeLon, items)
    }
}
