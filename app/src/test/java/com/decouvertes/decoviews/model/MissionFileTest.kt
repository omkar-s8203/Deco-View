package com.decouvertes.decoviews.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissionFileTest {

    // A mission as Mission Planner writes it: home, takeoff, two waypoints, RTL
    private val missionPlannerFile = """
        QGC WPL 110
        0	1	0	16	0	0	0	0	-35.363262	149.165237	584.090000	1
        1	0	3	22	0.00000000	0.00000000	0.00000000	0.00000000	0.00000000	0.00000000	20.000000	1
        2	0	3	16	5.00000000	0.00000000	0.00000000	0.00000000	-35.36130470	149.16305330	30.000000	1
        3	0	3	16	0.00000000	0.00000000	0.00000000	0.00000000	-35.35984440	149.16562820	40.000000	1
        4	0	3	20	0.00000000	0.00000000	0.00000000	0.00000000	0.00000000	0.00000000	0.000000	1
    """.trimIndent()

    @Test
    fun parsesMissionPlannerFile() {
        val parsed = WaypointFile.parse(missionPlannerFile)

        assertEquals(-35.363262, parsed.homeLat!!, 1e-9)
        assertEquals(149.165237, parsed.homeLon!!, 1e-9)
        assertEquals(listOf(22, 16, 16, 20), parsed.items.map { it.commandId })
        assertEquals(5f, parsed.items[1].param1)          // hold time
        assertEquals(40f, parsed.items[2].altitude)
        assertEquals(MissionItem.FRAME_GLOBAL_RELATIVE_ALT, parsed.items[2].frame)
        assertTrue(!parsed.items[0].isOnMap)               // takeoff has no position
        assertTrue(parsed.items[1].isOnMap)
    }

    @Test
    fun roundTripsThroughText() {
        val original = WaypointFile.parse(missionPlannerFile)
        val written = WaypointFile.write(original.items, original.homeLat!!, original.homeLon!!)
        val reparsed = WaypointFile.parse(written)

        assertTrue(written.startsWith("QGC WPL 110"))
        assertEquals(original.items.size, reparsed.items.size)
        original.items.zip(reparsed.items).forEach { (a, b) ->
            assertEquals(a.commandId, b.commandId)
            assertEquals(a.latitude, b.latitude, 1e-7)
            assertEquals(a.longitude, b.longitude, 1e-7)
            assertEquals(a.altitude, b.altitude, 1e-4f)
            assertEquals(a.param1, b.param1, 1e-4f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOtherFiles() {
        WaypointFile.parse("hello world")
    }

    @Test
    fun statsCountOnlyPositionedItems() {
        val parsed = WaypointFile.parse(missionPlannerFile)
        val stats = MissionMath.stats(parsed.items, parsed.homeLat, parsed.homeLon)

        assertEquals(2, stats.waypoints)
        assertEquals(40f, stats.maxAltitudeM)
        // home -> WP2 (~290 m) -> WP3 (~285 m)
        assertTrue("distance was ${stats.distanceM}", stats.distanceM in 500.0..650.0)
    }
}
