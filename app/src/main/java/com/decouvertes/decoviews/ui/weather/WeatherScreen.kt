package com.decouvertes.decoviews.ui.weather

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.decouvertes.decoviews.ui.components.HudControlHeight
import com.decouvertes.decoviews.ui.components.hudGlass
import com.decouvertes.decoviews.ui.theme.*
import com.decouvertes.decoviews.weather.FlightVerdict
import com.decouvertes.decoviews.weather.HourForecast
import com.decouvertes.decoviews.weather.WeatherAssessment
import com.decouvertes.decoviews.weather.WeatherRepository
import kotlin.math.max
import kotlin.math.roundToInt

fun verdictColor(v: FlightVerdict?): Color = when (v) {
    FlightVerdict.GOOD -> HudOk
    FlightVerdict.CAUTION -> HudWarn
    FlightVerdict.NO_FLY -> HudDanger
    null -> HudTextMuted
}

/** Compact wind readout for the HUD top bar; tap to open the full report. */
@Composable
fun WeatherChip(ui: WeatherUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = verdictColor(ui.verdict)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = HudGlass,
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        modifier = modifier.heightIn(min = HudControlHeight)
    ) {
        Row(
            modifier = Modifier.heightIn(min = HudControlHeight).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (ui.state is WeatherRepository.State.Loading) {
                CircularProgressIndicator(color = HudAccent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            } else {
                Icon(Icons.Default.Air, contentDescription = "Weather", tint = color, modifier = Modifier.size(16.dp))
            }
            Text(
                ui.report?.let { "%.1f m/s".format(it.windSpeed) } ?: "WEATHER",
                style = HudValueSmall,
                color = color
            )
        }
    }
}

/** Full flying-weather report. */
@Composable
fun WeatherDialog(
    ui: WeatherUi,
    place: WeatherPlace?,
    hasLocationPermission: Boolean,
    onRefresh: () -> Unit,
    onUsePhoneLocation: () -> Unit,
    onMaxWindChange: (Double) -> Unit,
    onDismiss: () -> Unit
) {
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onUsePhoneLocation()
    }
    // Refresh when opened (cheap; shows the cached report meanwhile)
    LaunchedEffect(Unit) { onRefresh() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = HudSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Air, null, tint = HudAccent)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Flying weather", color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text(placeLine(place, ui), color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh weather", tint = HudText) }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close", tint = HudText) }
                }

                val report = ui.report
                when {
                    report == null && ui.state is WeatherRepository.State.Failed ->
                        Note(Icons.Default.CloudOff, "${(ui.state as WeatherRepository.State.Failed).message}. Connect to the internet and refresh.", HudWarn)
                    report == null && place == null ->
                        Note(Icons.Default.LocationOff, "No location yet. Connect the drone, use your phone's location, or open the mission map on the flying area.", HudWarn)
                    report == null ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = HudAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Loading weather…", color = HudTextMuted)
                        }
                }

                if (report != null) {
                    VerdictBanner(ui)
                    if (ui.state is WeatherRepository.State.Failed) {
                        Note(Icons.Default.CloudOff, "Couldn't update: showing the last report.", HudWarn)
                    }

                    // Current conditions
                    val tiles = listOf(
                        Triple(Icons.Default.Air, "Wind", "%.1f m/s".format(report.windSpeed)),
                        Triple(Icons.Default.Storm, "Gusts", "%.1f m/s".format(report.windGust)),
                        Triple(Icons.Default.Height, "Wind 80–120 m", "%.1f m/s".format(report.maxWindAloft)),
                        Triple(Icons.Default.Thermostat, "Temperature", "%.0f °C".format(report.temperatureC)),
                        Triple(Icons.Default.WaterDrop, "Rain now", "%.1f mm".format(report.precipitationMm)),
                        Triple(Icons.Default.Cloud, "Clouds", "${report.cloudCoverPct} %"),
                        Triple(Icons.Default.Visibility, "Visibility", report.visibilityM?.let { if (it >= 10_000) "10+ km" else "%.1f km".format(it / 1000) } ?: "--"),
                        Triple(Icons.Default.WbSunny, "Conditions", WeatherAssessment.describe(report.weatherCode))
                    )
                    WindDirection(report.windDirectionDeg)
                    tiles.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (icon, label, value) -> Tile(icon, label, value, Modifier.weight(1f)) }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    // Next hours
                    Text("NEXT HOURS", color = HudText, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
                    HourlyStrip(report.hours, ui.limits.maxWind)
                }

                // Limit
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your drone's wind limit", color = HudText, style = MaterialTheme.typography.bodyMedium)
                        Text("Check the manufacturer's rating. Gust limit is set 30 % higher.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { onMaxWindChange(ui.limits.maxWind - 1) }) { Icon(Icons.Default.Remove, "Lower wind limit", tint = HudText) }
                    Text("${ui.limits.maxWind.roundToInt()} m/s", color = HudAccent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { onMaxWindChange(ui.limits.maxWind + 1) }) { Icon(Icons.Default.Add, "Raise wind limit", tint = HudText) }
                }

                // Location source
                if (place?.source != WeatherSource.DRONE) {
                    OutlinedButton(
                        onClick = {
                            if (hasLocationPermission) onUsePhoneLocation()
                            else permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        },
                        border = BorderStroke(1.dp, HudOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.MyLocation, null, tint = HudAccent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Use my location", color = HudText)
                    }
                }

                Text(
                    "Forecasts can be wrong: always check conditions at the field. Weather data by Open-Meteo.com (CC BY 4.0).",
                    color = HudTextMuted, fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun VerdictBanner(ui: WeatherUi) {
    val color = verdictColor(ui.verdict)
    val (title, icon) = when (ui.verdict) {
        FlightVerdict.GOOD -> "GOOD TO FLY" to Icons.Default.CheckCircle
        FlightVerdict.CAUTION -> "FLY WITH CAUTION" to Icons.Default.Warning
        FlightVerdict.NO_FLY -> "DON'T FLY" to Icons.Default.Block
        null -> "--" to Icons.Default.Info
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(alpha = 0.15f))
            .border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(title, color = color, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        }
        if (ui.issues.isEmpty()) {
            Text("Wind, rain and visibility are all within your limits.", color = HudText, style = MaterialTheme.typography.bodySmall)
        } else {
            ui.issues.forEach { issue ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier
                            .padding(top = 6.dp)
                            .size(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(verdictColor(issue.severity))
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(issue.text, color = HudText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun WindDirection(deg: Double) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Arrow points where the wind blows TO (from + 180°)
        Icon(
            Icons.Default.Navigation, null, tint = HudAccent,
            modifier = Modifier.size(22.dp).rotate((deg + 180).toFloat())
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "Wind from ${WeatherAssessment.compass(deg)} (${deg.roundToInt()}°)",
            color = HudText, style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun Tile(icon: ImageVector, label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(HudSurfaceVariant)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = HudAccent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, color = HudTextMuted, fontSize = 11.sp)
            Text(value, color = HudText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/** One column per hour: wind bar (with gust mark) scaled to the limit, rain chance. */
@Composable
private fun HourlyStrip(hours: List<HourForecast>, maxWind: Double) {
    val scaleMax = max(maxWind * 1.3, hours.maxOfOrNull { max(it.windGust, it.wind120) } ?: 1.0)
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        hours.forEach { h ->
            val windColor = when {
                max(h.windSpeed, h.wind120) > maxWind -> HudDanger
                max(h.windSpeed, h.wind120) > maxWind * 0.7 -> HudWarn
                else -> HudOk
            }
            Column(
                Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(HudSurfaceVariant)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(h.time, color = HudTextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Box(Modifier.height(56.dp).width(14.dp), contentAlignment = Alignment.BottomCenter) {
                    // Gust mark
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((h.windGust / scaleMax).toFloat().coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(3.dp))
                            .background(windColor.copy(alpha = 0.3f))
                    )
                    // Sustained wind
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((h.windSpeed / scaleMax).toFloat().coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(3.dp))
                            .background(windColor)
                    )
                }
                Text("%.0f".format(h.windSpeed), color = HudText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("gust %.0f".format(h.windGust), color = HudTextMuted, fontSize = 10.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.WaterDrop, null, tint = if (h.rainChancePct >= 50) HudWarn else HudTextMuted, modifier = Modifier.size(11.dp))
                    Text("${h.rainChancePct}%", color = if (h.rainChancePct >= 50) HudWarn else HudTextMuted, fontSize = 10.sp)
                }
            }
        }
    }
    Text("Bars: wind (solid) and gusts (light) in m/s at 10 m.", color = HudTextMuted, fontSize = 10.sp)
}

@Composable
private fun Note(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = HudText, style = MaterialTheme.typography.bodySmall)
    }
}

private fun placeLine(place: WeatherPlace?, ui: WeatherUi): String {
    val where = place?.let { p -> listOfNotNull(p.name, p.source.label).joinToString(" • ") } ?: "No location"
    val age = ui.report?.let {
        val min = ((System.currentTimeMillis() - it.fetchedAtMs) / 60_000).toInt()
        if (min < 1) "updated just now" else "updated $min min ago"
    }
    return listOfNotNull(where, age).joinToString(" • ")
}
