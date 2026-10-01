package com.decouvertes.decoviews.weather

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches flying weather from Open-Meteo (https://open-meteo.com, no API key).
 * Note: Open-Meteo's free API is for non-commercial use; commercial apps need their
 * paid plan, which only changes [BASE_URL] and adds an `apikey` parameter.
 *
 * The last report is kept in memory so the pilot still sees it (with its age) when offline.
 */
@Singleton
class WeatherRepository @Inject constructor(@ApplicationContext context: Context) {

    sealed interface State {
        data object Idle : State
        data object Loading : State
        data class Ready(val report: WeatherReport) : State
        data class Failed(val message: String, val last: WeatherReport?) : State
    }

    private val prefs = context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _limits = MutableStateFlow(
        WeatherLimits(
            maxWind = prefs.getFloat(KEY_MAX_WIND, 10f).toDouble(),
            maxGust = prefs.getFloat(KEY_MAX_GUST, 13f).toDouble()
        )
    )
    val limits: StateFlow<WeatherLimits> = _limits.asStateFlow()

    private val mutex = Mutex()

    fun setMaxWind(mps: Double) {
        val wind = mps.coerceIn(3.0, 25.0)
        // Gust limit follows the wind limit (typical drones tolerate gusts ~30 % above sustained)
        val limits = WeatherLimits(maxWind = wind, maxGust = wind * 1.3)
        _limits.value = limits
        prefs.edit()
            .putFloat(KEY_MAX_WIND, limits.maxWind.toFloat())
            .putFloat(KEY_MAX_GUST, limits.maxGust.toFloat())
            .apply()
    }

    /** Last successful report, whatever the current state. */
    val lastReport: WeatherReport?
        get() = when (val s = _state.value) {
            is State.Ready -> s.report
            is State.Failed -> s.last
            else -> null
        }

    suspend fun refresh(lat: Double, lon: Double) = mutex.withLock {
        val previous = lastReport
        _state.value = if (previous != null) State.Ready(previous) else State.Loading
        _state.value = try {
            State.Ready(withContext(Dispatchers.IO) { fetch(lat, lon) })
        } catch (e: Exception) {
            Timber.w("Weather fetch failed: ${e.message}")
            State.Failed(
                if (e is IOException) "No internet connection" else "Weather service error",
                previous
            )
        }
    }

    private fun fetch(lat: Double, lon: Double): WeatherReport {
        val url = String.format(
            Locale.US,
            "%s?latitude=%.5f&longitude=%.5f" +
                "&current=temperature_2m,precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,cloud_cover,visibility" +
                "&hourly=wind_speed_10m,wind_gusts_10m,wind_speed_80m,wind_speed_120m,precipitation_probability,precipitation,weather_code,temperature_2m" +
                "&wind_speed_unit=ms&forecast_hours=6&timezone=auto",
            BASE_URL, lat, lon
        )
        val connection = URL(url).openConnection() as HttpURLConnection
        val body = try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "DecoViews/1.0 (Android)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        return parse(JSONObject(body), lat, lon)
    }

    companion object {
        private const val BASE_URL = "https://api.open-meteo.com/v1/forecast"
        private const val KEY_MAX_WIND = "weather_max_wind"
        private const val KEY_MAX_GUST = "weather_max_gust"

        /** Parses an Open-Meteo forecast response (current + hourly blocks). */
        fun parse(json: JSONObject, lat: Double, lon: Double): WeatherReport {
            val c = json.getJSONObject("current")
            val h = json.getJSONObject("hourly")
            val times = h.getJSONArray("time")
            fun arr(name: String) = h.optJSONArray(name)
            fun num(name: String, i: Int) = arr(name)?.optDouble(i, 0.0)?.takeUnless { it.isNaN() } ?: 0.0
            val hours = (0 until times.length()).map { i ->
                HourForecast(
                    time = times.getString(i).substringAfter('T'),
                    windSpeed = num("wind_speed_10m", i),
                    windGust = num("wind_gusts_10m", i),
                    wind80 = num("wind_speed_80m", i),
                    wind120 = num("wind_speed_120m", i),
                    rainChancePct = num("precipitation_probability", i).toInt(),
                    precipitationMm = num("precipitation", i),
                    temperatureC = num("temperature_2m", i),
                    weatherCode = num("weather_code", i).toInt()
                )
            }
            return WeatherReport(
                latitude = lat,
                longitude = lon,
                fetchedAtMs = System.currentTimeMillis(),
                temperatureC = c.optDouble("temperature_2m", 0.0),
                windSpeed = c.optDouble("wind_speed_10m", 0.0),
                windGust = c.optDouble("wind_gusts_10m", 0.0),
                windDirectionDeg = c.optDouble("wind_direction_10m", 0.0),
                precipitationMm = c.optDouble("precipitation", 0.0),
                cloudCoverPct = c.optInt("cloud_cover", 0),
                visibilityM = c.optDouble("visibility").takeUnless { it.isNaN() },
                weatherCode = c.optInt("weather_code", 0),
                hours = hours
            )
        }
    }
}
