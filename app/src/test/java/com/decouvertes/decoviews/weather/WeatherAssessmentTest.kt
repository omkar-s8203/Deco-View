package com.decouvertes.decoviews.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherAssessmentTest {

    private val limits = WeatherLimits(maxWind = 10.0, maxGust = 13.0)

    private fun hour(wind: Double = 2.0, gust: Double = 3.0, w120: Double = 3.0, rain: Int = 0, code: Int = 1) =
        HourForecast("12:00", wind, gust, w120 - 0.5, w120, rain, 0.0, 20.0, code)

    private fun report(
        wind: Double = 2.0,
        gust: Double = 3.0,
        precip: Double = 0.0,
        code: Int = 1,
        temp: Double = 20.0,
        visibility: Double? = 30_000.0,
        hours: List<HourForecast> = List(6) { hour() }
    ) = WeatherReport(0.0, 0.0, 0L, temp, wind, gust, 270.0, precip, 20, visibility, code, hours)

    @Test
    fun calmDayIsGood() {
        val (verdict, issues) = WeatherAssessment.assess(report(), limits)
        assertEquals(FlightVerdict.GOOD, verdict)
        assertTrue(issues.isEmpty())
    }

    @Test
    fun windNearTheLimitIsCautionAndAboveIsNoFly() {
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(report(wind = 8.0, gust = 9.0), limits).first)
        assertEquals(FlightVerdict.NO_FLY, WeatherAssessment.assess(report(wind = 11.0, gust = 12.0), limits).first)
        assertEquals(FlightVerdict.NO_FLY, WeatherAssessment.assess(report(gust = 14.0), limits).first)
    }

    @Test
    fun strongWindAtDroneHeightCountsEvenWhenCalmOnTheGround() {
        val calmGroundWindyAloft = report(wind = 3.0, gust = 4.0, hours = List(6) { hour(w120 = 12.0) })
        val (verdict, issues) = WeatherAssessment.assess(calmGroundWindyAloft, limits)
        assertEquals(FlightVerdict.NO_FLY, verdict)
        assertTrue(issues.any { "80–120 m" in it.text })
    }

    @Test
    fun rainAndStorms() {
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(report(precip = 0.2, code = 61), limits).first)
        assertEquals(FlightVerdict.NO_FLY, WeatherAssessment.assess(report(precip = 2.0, code = 63), limits).first)
        assertEquals(FlightVerdict.NO_FLY, WeatherAssessment.assess(report(code = 95), limits).first)
        // Storm forecast within 3 hours
        val stormSoon = report(hours = listOf(hour(), hour(code = 95)) + List(4) { hour() })
        assertEquals(FlightVerdict.NO_FLY, WeatherAssessment.assess(stormSoon, limits).first)
        // Likely rain soon
        val rainSoon = report(hours = listOf(hour(rain = 70)) + List(5) { hour() })
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(rainSoon, limits).first)
    }

    @Test
    fun coldHeatAndFog() {
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(report(temp = -5.0), limits).first)
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(report(temp = 43.0), limits).first)
        assertEquals(FlightVerdict.CAUTION, WeatherAssessment.assess(report(visibility = 400.0), limits).first)
    }

    @Test
    fun issuesAreSortedWorstFirst() {
        val (_, issues) = WeatherAssessment.assess(report(wind = 12.0, temp = -3.0), limits)
        assertEquals(FlightVerdict.NO_FLY, issues.first().severity)
    }

    @Test
    fun compassNames() {
        assertEquals("N", WeatherAssessment.compass(0.0))
        assertEquals("N", WeatherAssessment.compass(355.0))
        assertEquals("E", WeatherAssessment.compass(90.0))
        assertEquals("SW", WeatherAssessment.compass(225.0))
        assertEquals("WNW", WeatherAssessment.compass(290.0))
    }
}
