package com.decouvertes.decoviews.terrain

import androidx.compose.runtime.Immutable
import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.MissionMath
import kotlin.math.ceil
import kotlin.math.max

/**
 * Terrain along a mission's flight path, compared with the planned altitude.
 * All heights are metres relative to the home ground (the altitude frame missions use).
 */
@Immutable
data class TerrainProfile(
    val samples: List<Sample>,
    val marks: List<Mark>,
    /** Home ground elevation above mean sea level (m). */
    val homeElevationAmsl: Double,
    val minClearanceThreshold: Double
) {
    @Immutable
    data class Sample(
        val distance: Double,
        val lat: Double,
        val lon: Double,
        /** Ground height relative to home ground. */
        val terrain: Double,
        /** Planned drone height relative to home ground. */
        val plan: Double,
        /** True on cruise legs (not during takeoff climb / landing descent at the ground). */
        val cruising: Boolean
    ) {
        val clearance: Double get() = plan - terrain
    }

    /** Vertical marker on the graph (home, waypoint numbers, RTL, land). */
    @Immutable
    data class Mark(val distance: Double, val label: String)

    val totalDistance: Double get() = samples.lastOrNull()?.distance ?: 0.0

    /** Lowest clearance while cruising, or null if the mission has no cruise legs. */
    val lowest: Sample? get() = samples.filter { it.cruising }.minByOrNull { it.clearance }

    /** Cruise samples closer to the ground than the threshold (below 0 = through the terrain). */
    fun isDanger(s: Sample): Boolean = s.cruising && s.clearance < minClearanceThreshold

    val dangerCount: Int get() = samples.count { isDanger(it) }

    val collides: Boolean get() = samples.any { it.cruising && it.clearance < 0 }

    /** Consecutive danger samples as lat/lon runs, for drawing on the map. */
    fun dangerRuns(): List<List<Pair<Double, Double>>> {
        val runs = mutableListOf<List<Pair<Double, Double>>>()
        var current = mutableListOf<Pair<Double, Double>>()
        for (s in samples) {
            if (isDanger(s)) current += s.lat to s.lon
            else if (current.isNotEmpty()) {
                runs += current
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) runs += current
        return runs.filter { it.size >= 2 }
    }
}

/**
 * A point of the planned 3D path (height relative to home ground).
 * [source] = index of the mission item whose altitude sets this height (null = on the ground);
 * [creator] = index of the mission item that produced this point (null = home).
 */
data class PathNode(
    val lat: Double,
    val lon: Double,
    val height: Double,
    val label: String?,
    val source: Int? = null,
    val creator: Int? = null
)

object TerrainPath {

    /**
     * Turns mission items into the path the vehicle will fly, the way ArduPilot does:
     * takeoff climbs vertically, waypoints are joined by straight 3D lines, LAND descends
     * at its position, RTL flies home at the current height then descends.
     * Returns an empty list when nothing is positioned on the map.
     */
    fun build(items: List<MissionItem>, homeLat: Double?, homeLon: Double?, homeElevationAmsl: Double?): List<PathNode> {
        val nodes = mutableListOf<PathNode>()
        val firstPositioned = items.firstOrNull { it.isOnMap } ?: return emptyList()
        val startLat = homeLat ?: firstPositioned.latitude
        val startLon = homeLon ?: firstPositioned.longitude
        var lat = startLat
        var lon = startLon
        var height = 0.0
        var source: Int? = null
        nodes += PathNode(lat, lon, 0.0, if (homeLat != null) "H" else null)

        items.forEachIndexed { index, item ->
            val label = "${index + 1}"
            val itemHeight = heightOf(item, homeElevationAmsl)
            when (item.command) {
                MissionCommand.TAKEOFF -> {
                    height = itemHeight
                    source = index
                    nodes += PathNode(lat, lon, height, label, source, index)
                }
                MissionCommand.RETURN_TO_LAUNCH -> {
                    lat = startLat; lon = startLon
                    nodes += PathNode(lat, lon, height, "RTL", source, index)
                    height = 0.0
                    source = null
                    nodes += PathNode(lat, lon, 0.0, null, null, index)
                }
                MissionCommand.LAND -> {
                    if (item.isOnMap) { lat = item.latitude; lon = item.longitude }
                    nodes += PathNode(lat, lon, height, label, source, index)
                    height = 0.0
                    source = null
                    nodes += PathNode(lat, lon, 0.0, null, null, index)
                }
                else -> if (item.isOnMap) {
                    lat = item.latitude; lon = item.longitude
                    height = itemHeight
                    source = index
                    nodes += PathNode(lat, lon, height, label, source, index)
                }
            }
        }
        return nodes
    }

    /** Item altitude as height above home ground. */
    fun heightOf(item: MissionItem, homeElevationAmsl: Double?): Double = when (item.frame) {
        MissionItem.FRAME_GLOBAL -> item.altitude - (homeElevationAmsl ?: 0.0) // AMSL
        else -> item.altitude.toDouble() // relative to home (terrain-follow frames treated as relative)
    }

    /** Item altitude (in the item's own frame) that puts it at [height] above home ground. */
    fun altitudeFor(item: MissionItem, height: Double, homeElevationAmsl: Double?): Float = when (item.frame) {
        MissionItem.FRAME_GLOBAL -> (height + (homeElevationAmsl ?: 0.0)).toFloat()
        else -> height.toFloat()
    }

    /**
     * Evenly spaced sample point along the path. [leg] is the index of the node pair
     * (nodes[leg] -> nodes[leg + 1]) it lies on and [t] its position along that leg (0..1).
     */
    data class RawSample(
        val distance: Double,
        val lat: Double,
        val lon: Double,
        val height: Double,
        val cruising: Boolean,
        val leg: Int = 0,
        val t: Double = 0.0
    )

    fun sample(nodes: List<PathNode>, maxSamples: Int = 1200, minStepM: Double = 5.0): Pair<List<RawSample>, List<TerrainProfile.Mark>> {
        if (nodes.isEmpty()) return emptyList<RawSample>() to emptyList()
        val legLengths = nodes.zipWithNext { a, b -> MissionMath.distance(a.lat, a.lon, b.lat, b.lon) }
        val total = legLengths.sum()
        val step = max(minStepM, total / maxSamples)

        val samples = mutableListOf<RawSample>()
        val marks = mutableListOf<TerrainProfile.Mark>()
        var travelled = 0.0
        nodes.first().label?.let { marks += TerrainProfile.Mark(0.0, it) }

        nodes.zipWithNext().forEachIndexed { i, (a, b) ->
            val length = legLengths[i]
            // Cruise = moving horizontally with both ends in the air
            val cruising = length > 0.5 && a.height > 0.0 && b.height > 0.0
            val count = max(1, ceil(length / step).toInt())
            for (k in 0..count) {
                if (k == 0 && samples.isNotEmpty() && length > 0.5) continue // shared with previous leg's end
                val t = k.toDouble() / count
                samples += RawSample(
                    distance = travelled + length * t,
                    lat = a.lat + (b.lat - a.lat) * t,
                    lon = a.lon + (b.lon - a.lon) * t,
                    height = a.height + (b.height - a.height) * t,
                    cruising = cruising,
                    leg = i,
                    t = t
                )
            }
            travelled += length
            b.label?.let { marks += TerrainProfile.Mark(travelled, it) }
        }
        return samples to marks
    }
}
