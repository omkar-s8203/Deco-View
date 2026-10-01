package com.decouvertes.decoviews.terrain

import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import kotlin.math.ceil
import kotlin.math.max

/**
 * Automatic terrain-clearance fixes for a mission.
 *
 * Both strategies work on the sampled path from [TerrainPath] plus the ground height at every
 * sample (metres relative to home ground, same order as the samples):
 *
 * - [raiseWaypoints]: keeps the waypoints and raises only the altitudes that need it, by the
 *   smallest whole number of metres that puts every cruise sample at least `margin` above ground.
 * - [followTerrain]: inserts waypoints along each cruise leg so the drone holds roughly
 *   `targetAgl` above the ground (over hills and down into valleys).
 *
 * Altitudes are only ever raised, never lowered. Callers should re-sample after
 * [followTerrain] (new points change the path) and finish with [raiseWaypoints] until
 * [RaiseResult.raisedCount] is 0.
 */
object TerrainFixer {

    data class RaiseResult(
        val items: List<MissionItem>,
        /** Number of mission items whose altitude changed. */
        val raisedCount: Int,
        /** Largest single raise in metres. */
        val maxRaise: Double
    )

    data class FollowResult(val items: List<MissionItem>, val inserted: Int)

    /** Extra metres on top of the exact requirement, so rounding never leaves a sample just short. */
    private const val BUFFER_M = 1.0

    fun raiseWaypoints(
        items: List<MissionItem>,
        nodes: List<PathNode>,
        samples: List<TerrainPath.RawSample>,
        ground: List<Double>,
        margin: Double,
        homeElevationAmsl: Double?
    ): RaiseResult {
        require(samples.size == ground.size) { "One ground height per sample" }
        // Worst shortfall on each leg
        val deficitByLeg = HashMap<Int, Double>()
        samples.forEachIndexed { i, s ->
            if (!s.cruising) return@forEachIndexed
            val deficit = margin - (s.height - ground[i])
            if (deficit > 0) deficitByLeg[s.leg] = max(deficitByLeg[s.leg] ?: 0.0, deficit)
        }
        if (deficitByLeg.isEmpty()) return RaiseResult(items, 0, 0.0)

        // Raising both ends of a straight leg by D lifts every point of it by D
        val raiseByItem = HashMap<Int, Double>()
        deficitByLeg.forEach { (leg, deficit) ->
            val amount = ceil(deficit + BUFFER_M)
            listOfNotNull(nodes[leg].source, nodes[leg + 1].source).forEach { src ->
                raiseByItem[src] = max(raiseByItem[src] ?: 0.0, amount)
            }
        }

        val updated = items.mapIndexed { index, item ->
            val raise = raiseByItem[index] ?: return@mapIndexed item
            val height = TerrainPath.heightOf(item, homeElevationAmsl) + raise
            item.copy(altitude = TerrainPath.altitudeFor(item, height, homeElevationAmsl))
        }
        return RaiseResult(updated, raiseByItem.size, raiseByItem.values.max())
    }

    /**
     * Splits every cruise leg into chunks (at most [spacingM] long, shorter on steep ground) and
     * inserts a waypoint at each chunk boundary, [targetAgl] above the highest ground of the two
     * chunks it joins. Because
     * both ends of every chunk sit above that chunk's highest ground + [targetAgl], the straight
     * line between them clears it too. Existing waypoints are raised if their neighbouring
     * ground needs it. At most [maxInserted] waypoints are added (chunks grow to fit).
     */
    fun followTerrain(
        items: List<MissionItem>,
        nodes: List<PathNode>,
        samples: List<TerrainPath.RawSample>,
        ground: List<Double>,
        targetAgl: Double,
        homeElevationAmsl: Double?,
        spacingM: Double = 60.0,
        maxInserted: Int = 300
    ): FollowResult {
        require(samples.size == ground.size) { "One ground height per sample" }

        // Group samples by leg, with their distance along the leg
        data class LegSample(val along: Double, val ground: Double, val lat: Double, val lon: Double)
        val legSamples = HashMap<Int, MutableList<LegSample>>()
        val cruiseLegs = samples.filter { it.cruising }.map { it.leg }.toSortedSet()
        for (leg in cruiseLegs) {
            val onLeg = samples.withIndex().filter { it.value.leg == leg }
            val first = onLeg.first().value
            val last = onLeg.last().value
            // Leg length and start distance from the samples' position (t) along it
            val length = if (last.t - first.t > 1e-9) (last.distance - first.distance) / (last.t - first.t) else 0.0
            val start = first.distance - first.t * length
            legSamples[leg] = onLeg.map { (i, s) -> LegSample(s.distance - start, ground[i], s.lat, s.lon) }.toMutableList()
            // The shared point at t = 0 belongs to the previous leg: include it here too
            samples.withIndex().lastOrNull { it.value.leg == leg - 1 }?.let { (i, s) ->
                legSamples[leg]!!.add(0, LegSample(0.0, ground[i], s.lat, s.lon))
            }
        }

        // Adaptive chunks: a new waypoint every [spacingM] on gentle ground, closer together
        // where the ground rises or falls fast (so the drone never ends up far above a slope).
        // Loosen the limits if that would add more than [maxInserted] waypoints.
        var maxLen = spacingM
        var maxRange = max(5.0, targetAgl / 2)
        var boundaries: Map<Int, List<Int>>
        while (true) {
            boundaries = cruiseLegs.associateWith { leg ->
                segment(legSamples[leg].orEmpty().map { it.along to it.ground }, maxLen, maxRange)
            }
            val count = boundaries.values.sumOf { max(0, it.size - 2) }
            if (count <= maxInserted) break
            maxLen *= 1.5
            maxRange *= 2
        }

        val insertBefore = HashMap<Int, MutableList<MissionItem>>()
        val requiredBySource = HashMap<Int, Double>()

        for (leg in cruiseLegs) {
            val a = nodes[leg]
            val b = nodes[leg + 1]
            val pts = legSamples[leg] ?: continue
            val cuts = boundaries[leg] ?: continue
            if (cuts.size < 2) continue

            // Highest ground in each chunk (boundary points belong to both neighbours)
            val chunkMax = DoubleArray(cuts.size - 1) { k ->
                (cuts[k]..cuts[k + 1]).maxOf { pts[it].ground }
            }

            // Existing ends: never below the ground of their adjacent chunk + target
            a.source?.let { requiredBySource[it] = max(requiredBySource[it] ?: 0.0, chunkMax.first() + targetAgl) }
            b.source?.let { requiredBySource[it] = max(requiredBySource[it] ?: 0.0, chunkMax.last() + targetAgl) }

            // New points at the inner boundaries
            val creator = b.creator ?: continue
            val list = insertBefore.getOrPut(creator) { mutableListOf() }
            for (k in 1 until cuts.lastIndex) {
                val p = pts[cuts[k]]
                val height = max(chunkMax[k - 1], chunkMax[k]) + targetAgl
                list += MissionItem(
                    key = MissionItem.newKey(),
                    commandId = MissionCommand.WAYPOINT.id,
                    latitude = p.lat,
                    longitude = p.lon,
                    altitude = ceil(height).toFloat(),
                    frame = MissionItem.FRAME_GLOBAL_RELATIVE_ALT
                )
            }
        }

        val result = mutableListOf<MissionItem>()
        var inserted = 0
        items.forEachIndexed { index, item ->
            insertBefore[index]?.let {
                result += it
                inserted += it.size
            }
            val required = requiredBySource[index]
            val current = TerrainPath.heightOf(item, homeElevationAmsl)
            result += if (required != null && required > current) {
                item.copy(altitude = TerrainPath.altitudeFor(item, ceil(required), homeElevationAmsl))
            } else item
        }
        return FollowResult(result, inserted)
    }

    /**
     * Greedy split of one leg's samples ((distance along leg, ground)) into chunks no longer
     * than [maxLen] and whose ground varies by no more than [maxRange]. Returns the sample
     * indices of the chunk boundaries, including the first and last sample.
     */
    internal fun segment(points: List<Pair<Double, Double>>, maxLen: Double, maxRange: Double): List<Int> {
        if (points.size < 2) return points.indices.toList()
        val cuts = mutableListOf(0)
        var start = 0
        var lo = points[0].second
        var hi = lo
        for (j in 1 until points.size) {
            val g = points[j].second
            val tooLong = points[j].first - points[start].first > maxLen
            val tooSteep = max(hi, g) - minOf(lo, g) > maxRange
            // Keep chunks at least two samples long (about 10 m)
            if ((tooLong || tooSteep) && j - 1 - start >= 2) {
                start = j - 1
                cuts += start
                lo = minOf(points[start].second, g)
                hi = max(points[start].second, g)
            } else {
                lo = minOf(lo, g)
                hi = max(hi, g)
            }
        }
        if (cuts.last() != points.lastIndex) cuts += points.lastIndex
        return cuts
    }
}
