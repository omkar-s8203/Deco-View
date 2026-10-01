package com.decouvertes.decoviews.ui.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.model.MissionMath
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import com.decouvertes.decoviews.weather.FlightVerdict
import com.decouvertes.decoviews.weather.WeatherAssessment
import com.decouvertes.decoviews.weather.WeatherIssue
import com.decouvertes.decoviews.weather.WeatherLimits
import com.decouvertes.decoviews.weather.WeatherReport
import com.decouvertes.decoviews.weather.WeatherRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

/** Providers to try, coarse first. The fused provider only exists on Android 12+. */
private val LOCATION_PROVIDERS: List<String> = buildList {
    add(LocationManager.NETWORK_PROVIDER)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    add(LocationManager.GPS_PROVIDER)
}

/** Where the forecast is for. */
enum class WeatherSource(val label: String) {
    DRONE("Drone GPS"),
    PHONE("Your location"),
    MAP("Last map area")
}

data class WeatherPlace(val lat: Double, val lon: Double, val source: WeatherSource, val name: String? = null)

/** Report plus its verdict, ready for the UI. */
data class WeatherUi(
    val state: WeatherRepository.State,
    val report: WeatherReport?,
    val verdict: FlightVerdict?,
    val issues: List<WeatherIssue>,
    val limits: WeatherLimits
)

@HiltViewModel
class WeatherViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: WeatherRepository,
    private val telemetry: TelemetryRepository
) : ViewModel() {

    private val _place = MutableStateFlow<WeatherPlace?>(null)
    val place: StateFlow<WeatherPlace?> = _place.asStateFlow()

    val ui: StateFlow<WeatherUi> = combine(repository.state, repository.limits) { state, limits ->
        val report = when (state) {
            is WeatherRepository.State.Ready -> state.report
            is WeatherRepository.State.Failed -> state.last
            else -> null
        }
        val (verdict, issues) = report?.let { WeatherAssessment.assess(it, limits) } ?: (null to emptyList())
        WeatherUi(state, report, verdict, issues, limits)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, WeatherUi(WeatherRepository.State.Idle, null, null, emptyList(), repository.limits.value))

    private var phoneLocation: Pair<Double, Double>? = null

    init {
        // Keep the report fresh: every 15 min, or sooner if the location moved > 2 km
        viewModelScope.launch {
            while (true) {
                refreshIfStale()
                delay(60_000)
            }
        }
    }

    val hasLocationPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun refreshNow() {
        viewModelScope.launch { refresh(force = true) }
    }

    fun setMaxWind(mps: Double) = repository.setMaxWind(mps)

    /** Called once location permission is granted: gets a fresh phone fix, then refreshes. */
    @SuppressLint("MissingPermission")
    fun usePhoneLocation() {
        if (!hasLocationPermission) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val provider = LOCATION_PROVIDERS
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return
        val noCancel: android.os.CancellationSignal? = null
        LocationManagerCompat.getCurrentLocation(lm, provider, noCancel, ContextCompat.getMainExecutor(context)) { location: Location? ->
            if (location != null) {
                phoneLocation = location.latitude to location.longitude
                refreshNow()
            }
        }
    }

    private suspend fun refreshIfStale() {
        val report = repository.lastReport
        val place = resolvePlace() ?: return
        val moved = report?.let { MissionMath.distance(it.latitude, it.longitude, place.lat, place.lon) > 2_000 } ?: true
        val old = report?.let { System.currentTimeMillis() - it.fetchedAtMs > 15 * 60_000 } ?: true
        if (moved || old || _place.value?.source != place.source) refresh(force = false)
    }

    private suspend fun refresh(force: Boolean) {
        val place = resolvePlace() ?: return
        _place.value = place.copy(name = _place.value?.takeIf { same(it, place) }?.name)
        repository.refresh(place.lat, place.lon)
        if (_place.value?.name == null) {
            val name = placeName(place.lat, place.lon)
            _place.value = _place.value?.copy(name = name)
        }
    }

    private fun same(a: WeatherPlace, b: WeatherPlace) =
        MissionMath.distance(a.lat, a.lon, b.lat, b.lon) < 1_000

    /** Best location: drone GPS, then the phone, then the last area viewed on the mission map. */
    @SuppressLint("MissingPermission")
    private fun resolvePlace(): WeatherPlace? {
        val drone = telemetry.droneState.value
        if (drone.isConnected && drone.hasPosition) return WeatherPlace(drone.latitude, drone.longitude, WeatherSource.DRONE)

        phoneLocation?.let { return WeatherPlace(it.first, it.second, WeatherSource.PHONE) }
        if (hasLocationPermission) {
            val lm = context.getSystemService(LocationManager::class.java)
            val last = LOCATION_PROVIDERS
                .firstNotNullOfOrNull { runCatching { lm?.getLastKnownLocation(it) }.getOrNull() }
            if (last != null) return WeatherPlace(last.latitude, last.longitude, WeatherSource.PHONE)
        }

        val prefs = context.getSharedPreferences("mission_map", Context.MODE_PRIVATE)
        if (prefs.contains("lat")) {
            return WeatherPlace(prefs.getFloat("lat", 0f).toDouble(), prefs.getFloat("lon", 0f).toDouble(), WeatherSource.MAP)
        }
        return null
    }

    @Suppress("DEPRECATION") // The listener API is Android 13+; this runs off the main thread
    private suspend fun placeName(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        runCatching {
            Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()?.let {
                it.locality ?: it.subAdminArea ?: it.adminArea
            }
        }.getOrNull()
    }
}
