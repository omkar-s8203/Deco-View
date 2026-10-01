package com.decouvertes.decoviews.terrain

import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainPathTest {

    private val homeLat = -35.363262
    private val homeLon = 149.165237

    private fun wp(lat: Double, lon: Double, alt: Float, cmd: MissionCommand = MissionCommand.WAYPOINT) =
        MissionItem(MissionItem.newKey(), cmd.id, lat, lon, alt)

    private fun takeoff(alt: Float) = MissionItem(MissionItem.newKey(), MissionCommand.TAKEOFF.id, altitude = alt)
    private fun rtl() = MissionItem(MissionItem.newKey(), MissionCommand.RETURN_TO_LAUNCH.id)

    @Test
    fun takeoffClimbsVerticallyAtHomeThenFliesToWaypoints() {
        val nodes = TerrainPath.build(
            listOf(takeoff(20f), wp(-35.3610, 149.1650, 40f), rtl()),
            homeLat, homeLon, homeElevationAmsl = 584.0
        )
        // home(0) -> takeoff(20, same place) -> wp(40) -> RTL at wp height over home -> land at home
        assertEquals(listOf(0.0, 20.0, 40.0, 40.0, 0.0), nodes.map { it.height })
        assertEquals(homeLat, nodes[1].lat, 0.0)
        assertEquals(homeLat, nodes[3].lat, 0.0) // RTL flies back home
        assertEquals(listOf("H", "1", "2", "RTL", null), nodes.map { it.label })
    }

    @Test
    fun absoluteAltitudesAreConvertedToHeightAboveHome() {
        val amsl = MissionItem(MissionItem.newKey(), 16, -35.3610, 149.1650, altitude = 650f, frame = MissionItem.FRAME_GLOBAL)
        val nodes = TerrainPath.build(listOf(amsl), homeLat, homeLon, homeElevationAmsl = 600.0)
        assertEquals(50.0, nodes.last().height, 1e-6)
    }

    @Test
    fun samplingIsDenseAndOnlyCruiseLegsCount() {
        val nodes = TerrainPath.build(
            listOf(takeoff(20f), wp(-35.3610, 149.1650, 40f), rtl()),
            homeLat, homeLon, 584.0
        )
        val (samples, marks) = TerrainPath.sample(nodes)

        // ~250 m out and back: at most 5 m between samples
        assertTrue(samples.size > 90)
        samples.zipWithNext().forEach { (a, b) -> assertTrue(b.distance - a.distance <= 5.0 + 1e-6) }
        // Heights interpolate linearly along the leg to the waypoint
        val out = samples.filter { it.cruising && it.distance < samples.maxOf { s -> s.distance } / 2 }
        assertTrue(out.first().height < out.last().height)
        // The takeoff climb and final descent (at the ground) are not "cruising"
        assertFalse(samples.first().cruising)
        assertFalse(samples.last().cruising)
        assertEquals(listOf("H", "1", "2", "RTL"), marks.map { it.label })
    }

    @Test
    fun profileFlagsLowClearanceAndCollisions() {
        fun s(d: Double, terrain: Double, plan: Double) = TerrainProfile.Sample(d, 0.0, 0.0, terrain, plan, cruising = true)
        val profile = TerrainProfile(
            samples = listOf(s(0.0, 0.0, 30.0), s(10.0, 20.0, 30.0), s(20.0, 35.0, 30.0), s(30.0, 0.0, 30.0)),
            marks = emptyList(),
            homeElevationAmsl = 0.0,
            minClearanceThreshold = 15.0
        )
        assertEquals(2, profile.dangerCount)          // 10 m clearance and -5 m
        assertTrue(profile.collides)                  // -5 m: through the hill
        assertEquals(-5.0, profile.lowest!!.clearance, 1e-9)
        assertEquals(1, profile.dangerRuns().size)
    }

    @Test
    fun nothingOnTheMapGivesNoPath() {
        assertTrue(TerrainPath.build(listOf(takeoff(20f)), homeLat, homeLon, 0.0).isEmpty())
        assertNull(TerrainProfile(emptyList(), emptyList(), 0.0, 10.0).lowest)
    }
}
