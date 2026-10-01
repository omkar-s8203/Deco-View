package com.decouvertes.decoviews.weather

import androidx.compose.runtime.Immutable

/** Current conditions plus the next hours, in SI units (m/s, °C, mm, m). */
@Immutable
data class WeatherReport(
    val latitude: Double,
    val longitude: Double,
    val fetchedAtMs: Long,
    val temperatureC: Double,
    val windSpeed: Double,
    val windGust: Double,
    val windDirectionDeg: Double,
    val precipitationMm: Double,
    val cloudCoverPct: Int,
    val visibilityM: Double?,
    val weatherCode: Int,
    val hours: List<HourForecast>
) {
    /** Strongest wind expected at drone heights (80–120 m) in the next hours. */
    val maxWindAloft: Double get() = hours.maxOfOrNull { max(it.wind80, it.wind120) } ?: windSpeed

    private fun max(a: Double, b: Double) = if (a > b) a else b
}

@Immutable
data class HourForecast(
    val time: String,          // local time "HH:mm"
    val windSpeed: Double,     // 10 m
    val windGust: Double,
    val wind80: Double,
    val wind120: Double,
    val rainChancePct: Int,
    val precipitationMm: Double,
    val temperatureC: Double,
    val weatherCode: Int
)

enum class FlightVerdict { GOOD, CAUTION, NO_FLY }

/** Why the verdict is what it is (shown as a list). */
@Immutable
data class WeatherIssue(val severity: FlightVerdict, val text: String)

/** Pilot limits (defaults suit most small multirotors; the wind limit is adjustable). */
data class WeatherLimits(
    /** Maximum sustained wind the drone handles (m/s). */
    val maxWind: Double = 10.0,
    /** Maximum gust (m/s). */
    val maxGust: Double = 13.0
)

object WeatherAssessment {

    /**
     * Rates flying conditions. Wind/gusts above 70 % of the limit are "caution", above the
     * limit "no-fly"; any rain is caution (most drones aren't waterproof), steady rain no-fly;
     * cold/heat hurt batteries; low visibility makes line of sight hard.
     */
    fun assess(r: WeatherReport, limits: WeatherLimits): Pair<FlightVerdict, List<WeatherIssue>> {
        val issues = mutableListOf<WeatherIssue>()
        fun add(sev: FlightVerdict, text: String) { issues += WeatherIssue(sev, text) }

        when {
            r.windSpeed > limits.maxWind -> add(FlightVerdict.NO_FLY, "Wind ${fmt(r.windSpeed)} m/s is above your ${fmt(limits.maxWind)} m/s limit")
            r.windSpeed > limits.maxWind * 0.7 -> add(FlightVerdict.CAUTION, "Wind ${fmt(r.windSpeed)} m/s is close to your ${fmt(limits.maxWind)} m/s limit")
        }
        when {
            r.windGust > limits.maxGust -> add(FlightVerdict.NO_FLY, "Gusts up to ${fmt(r.windGust)} m/s")
            r.windGust > limits.maxGust * 0.7 -> add(FlightVerdict.CAUTION, "Gusty: up to ${fmt(r.windGust)} m/s")
        }
        val aloft = r.maxWindAloft
        when {
            aloft > limits.maxWind -> add(FlightVerdict.NO_FLY, "Wind at 80–120 m reaches ${fmt(aloft)} m/s")
            aloft > limits.maxWind * 0.7 -> add(FlightVerdict.CAUTION, "Stronger wind higher up: ${fmt(aloft)} m/s at 80–120 m")
        }
        when {
            r.precipitationMm >= 1.0 || r.weatherCode in THUNDER -> add(FlightVerdict.NO_FLY, if (r.weatherCode in THUNDER) "Thunderstorm" else "Rain now (${fmt(r.precipitationMm)} mm)")
            r.precipitationMm > 0.0 || r.weatherCode in PRECIPITATION -> add(FlightVerdict.CAUTION, "Light rain or drizzle: most drones aren't waterproof")
        }
        val rainSoon = r.hours.take(3).maxOfOrNull { it.rainChancePct } ?: 0
        if (rainSoon >= 50) add(FlightVerdict.CAUTION, "$rainSoon % chance of rain in the next 3 hours")
        if (r.hours.take(3).any { it.weatherCode in THUNDER }) add(FlightVerdict.NO_FLY, "Thunderstorms expected within 3 hours")
        when {
            r.temperatureC < 0 -> add(FlightVerdict.CAUTION, "Below freezing (${fmt(r.temperatureC)} °C): batteries drain faster, keep them warm")
            r.temperatureC > 40 -> add(FlightVerdict.CAUTION, "Very hot (${fmt(r.temperatureC)} °C): watch battery and motor temperature")
        }
        r.visibilityM?.let {
            if (it < 1000) add(FlightVerdict.CAUTION, "Low visibility (${it.toInt()} m): hard to keep the drone in sight")
        }

        val verdict = issues.maxOfOrNull { it.severity } ?: FlightVerdict.GOOD
        return verdict to issues.sortedByDescending { it.severity }
    }

    /** WMO weather code to short text. */
    fun describe(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Unknown"
    }

    /** 16-point compass name for a wind direction (where the wind comes from). */
    fun compass(deg: Double): String {
        val names = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        return names[(((deg % 360) + 360) % 360 / 22.5 + 0.5).toInt() % 16]
    }

    private val THUNDER = setOf(95, 96, 99)
    private val PRECIPITATION = setOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86)

    private fun fmt(v: Double) = if (v >= 10) "%.0f".format(v) else "%.1f".format(v)
}
