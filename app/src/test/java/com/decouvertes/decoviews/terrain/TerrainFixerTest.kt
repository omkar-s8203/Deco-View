package com.decouvertes.decoviews.terrain

import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.MissionMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class TerrainFixerTest {

    // Home at the equator; missions head north (1 km ≈ 0.009 deg latitude)
    private val homeLat = 0.0
    private val homeLon = 10.0
    private val margin = 15.0

    /** Flat ground with a 100 m hill 1 km north of home (triangular, 400 m wide at the base). */
    private fun ground(lat: Double, lon: Double): Double {
        val north = MissionMath.distance(homeLat, lon, lat, lon) * if (lat >= homeLat) 1 else -1
        return max(0.0, 100.0 - abs(north - 1000.0) / 2.0)
    }

    private fun wp(northM: Double, alt: Float) =
        MissionItem(MissionItem.newKey(), MissionCommand.WAYPOINT.id, homeLat + northM / 111_195.0, homeLon, alt)

    private fun takeoff(alt: Float) = MissionItem(MissionItem.newKey(), MissionCommand.TAKEOFF.id, altitude = alt)

    private data class Path(val nodes: List<PathNode>, val samples: List<TerrainPath.RawSample>, val ground: List<Double>)

    private fun path(items: List<MissionItem>, homeElevation: Double = 0.0): Path {
        val nodes = TerrainPath.build(items, homeLat, homeLon, homeElevation)
        val (samples, _) = TerrainPath.sample(nodes)
        return Path(nodes, samples, samples.map { ground(it.lat, it.lon) })
    }

    private fun raiseUntilClear(items: List<MissionItem>, homeElevation: Double = 0.0): List<MissionItem> {
        var list = items
        repeat(12) {
            val p = path(list, homeElevation)
            val r = TerrainFixer.raiseWaypoints(list, p.nodes, p.samples, p.ground, margin, homeElevation)
            if (r.raisedCount == 0) return list
            list = r.items
        }
        error("did not converge")
    }

    private fun minCruiseClearance(items: List<MissionItem>, homeElevation: Double = 0.0): Double {
        val p = path(items, homeElevation)
        return p.samples.indices.filter { p.samples[it].cruising }.minOf { p.samples[it].height - p.ground[it] }
    }

    @Test
    fun raiseFixesAHillBetweenTwoWaypoints() {
        val mission = listOf(takeoff(30f), wp(200.0, 30f), wp(1800.0, 30f))
        assertTrue("starts unsafe", minCruiseClearance(mission) < 0)

        val fixed = raiseUntilClear(mission)

        assertTrue("clears margin: ${minCruiseClearance(fixed)}", minCruiseClearance(fixed) >= margin)
        // Same waypoints, altitudes only raised
        assertEquals(mission.map { it.key }, fixed.map { it.key })
        mission.zip(fixed).forEach { (a, b) -> assertTrue(b.altitude >= a.altitude) }
        // The hill (100 m) sits between WP1 and WP2: both end up above 100 + margin
        assertTrue(fixed[1].altitude >= 115f && fixed[2].altitude >= 115f)
    }

    @Test
    fun raiseLeavesSafeMissionsAlone() {
        val safe = listOf(takeoff(150f), wp(200.0, 150f), wp(1800.0, 150f))
        val p = path(safe)
        val r = TerrainFixer.raiseWaypoints(safe, p.nodes, p.samples, p.ground, margin, 0.0)
        assertEquals(0, r.raisedCount)
        assertEquals(safe, r.items)
    }

    @Test
    fun followTerrainAddsWaypointsAndHugsTheGround() {
        val mission = listOf(takeoff(30f), wp(200.0, 30f), wp(1800.0, 30f))
        val p = path(mission)
        val follow = TerrainFixer.followTerrain(mission, p.nodes, p.samples, p.ground, targetAgl = 30.0, homeElevationAmsl = 0.0)

        assertTrue("inserted ${follow.inserted}", follow.inserted >= 20) // 1.6 km leg at 60 m spacing
        val fixed = raiseUntilClear(follow.items)
        assertTrue(minCruiseClearance(fixed) >= margin)

        // Over the flat ground far from the hill the drone stays near the 30 m target
        // (a straight raise would have kept everything above the hilltop instead)
        val farFromHill = fixed.filter { it.isOnMap && abs(MissionMath.distance(homeLat, homeLon, it.latitude, it.longitude) - 1000.0) > 400 }
        assertTrue(farFromHill.isNotEmpty())
        farFromHill.forEach { assertTrue("alt ${it.altitude}", it.altitude <= 40f) }
    }

    @Test
    fun followTerrainStaysCloseToTheGroundOnSteepSlopes() {
        // A 100 m hill with 1:2 slopes: fixed 60 m chunks would leave the drone ~60 m too high
        val mission = listOf(takeoff(30f), wp(200.0, 30f), wp(1800.0, 30f))
        val p = path(mission)
        val follow = TerrainFixer.followTerrain(mission, p.nodes, p.samples, p.ground, targetAgl = 30.0, homeElevationAmsl = 0.0)
        val fixed = raiseUntilClear(follow.items)
        val q = path(fixed)
        val maxAgl = q.samples.indices.filter { q.samples[it].cruising }.maxOf { q.samples[it].height - q.ground[it] }
        assertTrue("max height above ground $maxAgl", maxAgl <= 2 * 30.0 + 5)
        assertTrue(minCruiseClearance(fixed) >= margin)
    }

    @Test
    fun segmentSplitsLongAndSteepStretches() {
        // 0..300 m flat, then a 100 m climb over 100 m
        val pts = (0..80).map { i -> val d = i * 5.0; d to if (d <= 300) 0.0 else (d - 300) }
        val cuts = TerrainFixer.segment(pts, maxLen = 60.0, maxRange = 15.0)
        assertEquals(0, cuts.first())
        assertEquals(pts.lastIndex, cuts.last())
        cuts.zipWithNext().forEach { (a, b) ->
            val span = pts.subList(a, b + 1)
            assertTrue(span.last().first - span.first().first <= 65.0)
            assertTrue(span.maxOf { it.second } - span.minOf { it.second } <= 20.0)
        }
    }

    @Test
    fun takeoffIsRaisedWhenTheFirstLegClimbsAHill() {
        // Takeoff at 10 m, first waypoint beyond the hill: the takeoff height controls that leg
        val mission = listOf(takeoff(10f), wp(1800.0, 30f))
        val fixed = raiseUntilClear(mission)
        assertTrue(fixed[0].altitude > 10f)
        assertTrue(minCruiseClearance(fixed) >= margin)
    }

    @Test
    fun absoluteAltitudesStayAbsolute() {
        val homeElevation = 500.0
        val amsl = MissionItem(MissionItem.newKey(), 16, homeLat + 1800 / 111_195.0, homeLon, altitude = 530f, frame = MissionItem.FRAME_GLOBAL)
        val mission = listOf(takeoff(30f), amsl)
        val fixed = raiseUntilClear(mission, homeElevation)
        assertEquals(MissionItem.FRAME_GLOBAL, fixed[1].frame)
        assertTrue("still AMSL: ${fixed[1].altitude}", fixed[1].altitude > 600f) // > 500 home + 100 hill
        assertTrue(minCruiseClearance(fixed, homeElevation) >= margin)
    }
}
