package com.decouvertes.decoviews.ui.screens

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.SYS_STATUS_SENSOR_NAMES
import com.decouvertes.decoviews.model.VehicleDetails
import com.decouvertes.decoviews.ui.components.StatusChip
import com.decouvertes.decoviews.ui.theme.*
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val NONE = "--"
private const val PREFS = "ui_prefs"
private const val KEY_BATTERY_CAPACITY = "battery_capacity_mah"
private const val HEARTBEAT_TIMEOUT_MS = 3_000L
private const val RC_TIMEOUT_MS = 2_000L

/** One label/value cell. A null value is shown as "--". */
private data class Kv(val label: String, val value: String?, val color: Color = HudText)

/**
 * Full vehicle diagnostics (vehicle, position, GPS, attitude, navigation, battery,
 * health, sensors, RC, mission, ADS-B and autopilot messages) in one scrollable page.
 */
@Composable
fun VehicleDataScreen(
    droneState: DroneState,
    details: VehicleDetails,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onBack: () -> Unit
) {
    // Ticks once a second so "time since" values stay current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var capacityMah by remember { mutableIntStateOf(prefs.getInt(KEY_BATTERY_CAPACITY, 0)) }
    var editCapacity by remember { mutableStateOf(false) }

    val live = droneState.isConnected

    Surface(modifier = Modifier.fillMaxSize(), color = HudBackground) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to camera", tint = HudText)
                }
                Text(
                    "Vehicle data",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = HudText,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    icon = if (live) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                    text = when {
                        live -> "LINK OK"
                        isConnecting -> "CONNECTING…"
                        else -> "CONNECT"
                    },
                    color = if (live) HudOk else HudAccent,
                    loading = isConnecting,
                    onClick = if (live || isConnecting) null else onConnect
                )
            }

            if (!live) {
                Text(
                    "Not connected. Values will appear once the telemetry link is up.",
                    color = HudWarn,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }

            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Adaptive(320.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalItemSpacing = 12.dp,
                modifier = Modifier.fillMaxSize()
            ) {
                item { VehicleCard(droneState, details, live, now) }
                item { PositionCard(droneState, details, live) }
                item { GpsCard(droneState, details, live) }
                item { AttitudeCard(droneState, details, live) }
                item { NavigationCard(droneState, details, live) }
                item {
                    BatteryCard(droneState, details, live, capacityMah, onSetCapacity = { editCapacity = true })
                }
                item { HealthCard(details, live, now) }
                item { SensorsCard(details, live) }
                item { RcCard(details, live, now) }
                item { MissionCard(details, live) }
                item { TrafficCard(droneState, details, live) }
                item(span = StaggeredGridItemSpan.FullLine) { MessagesCard(details, now) }
            }
        }
    }

    if (editCapacity) {
        CapacityDialog(
            current = capacityMah,
            onDismiss = { editCapacity = false },
            onSave = {
                capacityMah = it
                prefs.edit().putInt(KEY_BATTERY_CAPACITY, it).apply()
                editCapacity = false
            }
        )
    }
}

// --- Cards --------------------------------------------------------------------

@Composable
private fun VehicleCard(state: DroneState, d: VehicleDetails, live: Boolean, now: Long) {
    DataCard(Icons.Default.Flight, "Vehicle") {
        val firmware = listOfNotNull(d.autopilot, d.firmwareVersion).joinToString(" ").ifEmpty { null }
        KvGrid(
            Kv("Firmware", firmware.onlyIf(live)),
            Kv("Type", d.vehicleType.onlyIf(live)),
            Kv("System ID", d.systemId?.toString().onlyIf(live)),
            Kv("Component ID", d.componentId?.toString().onlyIf(live)),
            Kv("Armed", if (!live) null else if (state.isArmed) "ARMED" else "DISARMED", if (state.isArmed) HudDanger else HudText),
            Kv("Mode", state.flightMode.takeIf { live && state.hasHeartbeat }, HudWarn),
            Kv("State", d.systemState.onlyIf(live)),
            Kv("Heartbeat", heartbeatAge(d, now).onlyIf(live), heartbeatColor(d, now)),
            Kv("CPU load", d.cpuLoadPercent?.let { "%.1f%%".format(it) }.onlyIf(live), if ((d.cpuLoadPercent ?: 0f) > 80f) HudWarn else HudText)
        )
    }
}

@Composable
private fun PositionCard(state: DroneState, d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.Place, "Position") {
        val pos = live && state.hasPosition
        KvGrid(
            Kv("Latitude", "%.7f".format(Locale.US, state.latitude).takeIf { pos }),
            Kv("Longitude", "%.7f".format(Locale.US, state.longitude).takeIf { pos }),
            Kv("Alt MSL", d.altitudeMsl?.let { "%.1f m".format(it) }.onlyIf(pos)),
            Kv("Rel alt", "%.1f m".format(state.altitude).takeIf { live }),
            Kv(
                "Home",
                if (!live) null else if (state.hasHome) "%.5f, %.5f".format(Locale.US, state.homeLatitude, state.homeLongitude) else "not set",
                if (state.hasHome) HudText else HudTextMuted
            ),
            Kv("Home dist", state.distanceToHome?.let { formatMeters(it) }.onlyIf(live)),
            Kv("Home brg", state.bearingToHome?.let { "%03.0f°".format(it) }.onlyIf(live))
        )
    }
}

@Composable
private fun GpsCard(state: DroneState, d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.GpsFixed, "GPS") {
        val fix = when (state.gpsFixType) {
            0, 1 -> "No fix"
            2 -> "2D"
            3 -> "3D"
            4 -> "3D DGPS"
            5 -> "RTK float"
            6 -> "RTK fixed"
            else -> "Type ${state.gpsFixType}"
        }
        KvGrid(
            Kv("Fix", fix.takeIf { live }, if (state.gpsFixType >= 3) HudOk else HudWarn),
            Kv("Satellites", state.satelliteCount.toString().takeIf { live }, if (state.satelliteCount >= 6) HudText else HudWarn),
            Kv("HDOP", d.hdop?.let { "%.2f".format(it) }.onlyIf(live), dopColor(d.hdop)),
            Kv("VDOP", d.vdop?.let { "%.2f".format(it) }.onlyIf(live), dopColor(d.vdop))
        )
    }
}

@Composable
private fun AttitudeCard(state: DroneState, d: VehicleDetails, live: Boolean) {
    val has = live && d.yawDeg != null
    DataCard(Icons.Default.FlightTakeoff, "Attitude") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AttitudeBall(state.pitch, state.roll, has, Modifier.size(104.dp))
            Spacer(Modifier.width(16.dp))
            KvColumn(
                Kv("Roll", "%.1f°".format(Math.toDegrees(state.roll.toDouble())).takeIf { has }),
                Kv("Pitch", "%.1f°".format(Math.toDegrees(state.pitch.toDouble())).takeIf { has }),
                Kv("Yaw", d.yawDeg?.let { "%.1f°".format(it) }.onlyIf(has))
            )
        }
    }
}

@Composable
private fun NavigationCard(state: DroneState, d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.Explore, "Navigation") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompassDial(state.heading, live, Modifier.size(104.dp))
            Spacer(Modifier.width(16.dp))
            KvColumn(
                Kv("Heading", "%03d°".format(state.heading).takeIf { live }),
                Kv("Ground spd", "%.1f m/s".format(state.groundSpeed).takeIf { live }),
                Kv("Air spd", d.airSpeed?.let { "%.1f m/s".format(it) }.onlyIf(live)),
                Kv("Vert spd", "%+.1f m/s".format(state.climbRate).takeIf { live }),
                Kv("Throttle", "${state.throttle}%".takeIf { live })
            )
        }
    }
}

@Composable
private fun BatteryCard(state: DroneState, d: VehicleDetails, live: Boolean, capacityMah: Int, onSetCapacity: () -> Unit) {
    DataCard(Icons.Default.BatteryFull, "Battery") {
        val pct = state.batteryRemainingPercent
        // Prefer the autopilot's estimate; otherwise estimate from the capacity the pilot entered
        val estimateS: Int? = d.batteryTimeRemainingS ?: run {
            val current = d.batteryCurrentA ?: return@run null
            if (capacityMah <= 0 || current < 0.5f) return@run null
            val remainingMah = when {
                d.batteryConsumedMah != null -> (capacityMah - d.batteryConsumedMah).coerceAtLeast(0)
                pct >= 0 -> capacityMah * pct / 100
                else -> return@run null
            }
            (remainingMah / (current * 1000f) * 3600f).roundToInt()
        }
        KvGrid(
            Kv("Voltage", "%.2f V".format(state.batteryVoltage).takeIf { live }),
            Kv("Current", d.batteryCurrentA?.let { "%.1f A".format(it) }.onlyIf(live)),
            Kv("Remaining", "$pct%".takeIf { live && pct >= 0 }, if (pct in 0..20) HudDanger else if (pct in 21..40) HudWarn else HudText),
            Kv("Type", d.batteryType.onlyIf(live)),
            Kv("Consumed", d.batteryConsumedMah?.let { "$it mAh" }.onlyIf(live)),
            Kv("Time remaining", estimateS?.let { "%d:%02d".format(it / 60, it % 60) }.onlyIf(live))
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (capacityMah > 0) Text("Capacity $capacityMah mAh", color = HudTextMuted, style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = onSetCapacity) {
                Text(if (capacityMah > 0) "Change" else "Set capacity", color = HudAccent)
            }
        }
    }
}

@Composable
private fun HealthCard(d: VehicleDetails, live: Boolean, now: Long) {
    DataCard(Icons.Default.MonitorHeart, "Health") {
        val hbOk = live && d.lastHeartbeatMs > 0 && now - d.lastHeartbeatMs < HEARTBEAT_TIMEOUT_MS
        val unhealthy = unhealthySensors(d)
        val present = d.sensorsPresent?.let { Integer.bitCount(it) }
        val enabled = d.sensorsEnabled?.let { Integer.bitCount(it) }
        val healthy = if (d.sensorsPresent != null && d.sensorsHealthy != null) Integer.bitCount(d.sensorsPresent and d.sensorsHealthy) else null
        val ekfMax = listOfNotNull(d.ekfVelVar, d.ekfPosHorizVar, d.ekfPosVertVar, d.ekfCompassVar).maxOrNull()
        val vibeMax = listOfNotNull(d.vibeX, d.vibeY, d.vibeZ).maxOrNull()

        KvGrid(
            Kv("Heartbeat", if (!live) null else if (hbOk) "OK" else "FAIL", if (hbOk) HudOk else HudDanger),
            Kv(
                "Sensors",
                when {
                    !live || d.sensorsPresent == null -> null
                    unhealthy.isEmpty() -> "OK"
                    else -> "DEGRADED"
                },
                if (unhealthy.isEmpty()) HudOk else HudWarn
            ),
            Kv("Present", present?.toString().onlyIf(live)),
            Kv("Enabled", enabled?.toString().onlyIf(live)),
            Kv("Healthy", healthy?.toString().onlyIf(live)),
            Kv(
                "EKF",
                ekfMax?.let { if (it < 0.5f) "OK" else if (it < 0.8f) "WARN" else "BAD" }.onlyIf(live),
                ekfMax?.let { if (it < 0.5f) HudOk else if (it < 0.8f) HudWarn else HudDanger } ?: HudText
            ),
            Kv("EKF vel var", d.ekfVelVar?.let { "%.2f".format(it) }.onlyIf(live), varianceColor(d.ekfVelVar)),
            Kv("EKF pos H var", d.ekfPosHorizVar?.let { "%.2f".format(it) }.onlyIf(live), varianceColor(d.ekfPosHorizVar)),
            Kv("EKF pos V var", d.ekfPosVertVar?.let { "%.2f".format(it) }.onlyIf(live), varianceColor(d.ekfPosVertVar)),
            Kv("EKF compass var", d.ekfCompassVar?.let { "%.2f".format(it) }.onlyIf(live), varianceColor(d.ekfCompassVar)),
            Kv(
                "Vibration",
                vibeMax?.let { if (it < 30f) "OK" else if (it < 60f) "HIGH" else "BAD" }.onlyIf(live),
                vibeMax?.let { if (it < 30f) HudOk else if (it < 60f) HudWarn else HudDanger } ?: HudText
            ),
            Kv("Clipping", d.vibeClipping?.toString().onlyIf(live), if ((d.vibeClipping ?: 0) > 0) HudWarn else HudText),
            Kv("Vibe X", d.vibeX?.let { "%.1f".format(it) }.onlyIf(live), vibeColor(d.vibeX)),
            Kv("Vibe Y", d.vibeY?.let { "%.1f".format(it) }.onlyIf(live), vibeColor(d.vibeY)),
            Kv("Vibe Z", d.vibeZ?.let { "%.1f".format(it) }.onlyIf(live), vibeColor(d.vibeZ))
        )
        if (live && unhealthy.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Failing: ${unhealthy.joinToString()}", color = HudWarn, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SensorsCard(d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.Sensors, "Sensors & link") {
        KvGrid(
            Kv("Mag field", d.magFieldMgauss?.let { "%.0f mG".format(it) }.onlyIf(live)),
            Kv("Baro temp", d.baroTempC?.let { "%.1f °C".format(it) }.onlyIf(live)),
            Kv("Pressure", d.baroPressureHpa?.let { "%.1f hPa".format(it) }.onlyIf(live)),
            Kv("Radio (local)", d.radioRssi?.let { "$it / noise ${d.radioNoise ?: NONE}" }.onlyIf(live)),
            Kv("Radio (remote)", d.radioRemoteRssi?.let { "$it / noise ${d.radioRemoteNoise ?: NONE}" }.onlyIf(live)),
            Kv("Wind", d.windSpeed?.let { "%.1f m/s @ %03.0f°".format(it, d.windDirection ?: 0f) }.onlyIf(live)),
            Kv("Wind (vert)", d.windVertical?.let { "%+.1f m/s".format(it) }.onlyIf(live))
        )
    }
}

@Composable
private fun RcCard(d: VehicleDetails, live: Boolean, now: Long) {
    DataCard(Icons.Default.SettingsRemote, "RC input") {
        val receiving = live && d.rcChannels.isNotEmpty() && now - d.lastRcMs < RC_TIMEOUT_MS
        KvGrid(
            Kv("Status", if (!live) null else if (receiving) "OK" else "NO INPUT", if (receiving) HudOk else HudWarn),
            Kv("RSSI", d.rcRssi?.toString().onlyIf(live)),
            Kv("Channels", d.rcChannels.size.takeIf { it > 0 }?.toString().onlyIf(live))
        )
        if (receiving) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                d.rcChannels.forEachIndexed { i, pwm -> ChannelBar(i + 1, pwm) }
            }
        } else {
            EmptyNote("No RC channel data")
        }
    }
}

@Composable
private fun MissionCard(d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.Flag, "Mission") {
        KvGrid(
            Kv("Waypoint", d.missionSeq?.let { seq -> if (d.missionTotal != null) "$seq / ${d.missionTotal}" else "$seq" }.onlyIf(live)),
            Kv("Dist to next WP", d.wpDistance?.let { formatMeters(it.toDouble()) }.onlyIf(live))
        )
        if (!live || d.missionTotal == null) EmptyNote("No mission loaded")
    }
}

@Composable
private fun TrafficCard(state: DroneState, d: VehicleDetails, live: Boolean) {
    DataCard(Icons.Default.Warning, "ADS-B traffic") {
        val contacts = if (live) d.traffic.values.sortedBy { distance(state, it.latitude, it.longitude) ?: Double.MAX_VALUE } else emptyList()
        if (contacts.isEmpty()) {
            EmptyNote("No ADS-B traffic reported. Requires an ADS-B receiver on the vehicle.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                contacts.take(10).forEach { c ->
                    val dist = distance(state, c.latitude, c.longitude)
                    val close = dist != null && dist < 2000
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            c.callsign.ifEmpty { "%06X".format(c.icao) },
                            color = if (close) HudDanger else HudText,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${dist?.let { formatMeters(it) } ?: NONE}  ${"%.0f".format(c.altitudeM)} m  ${"%03.0f".format(c.headingDeg)}°",
                            color = HudTextMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessagesCard(d: VehicleDetails, now: Long) {
    DataCard(Icons.AutoMirrored.Filled.Message, "Autopilot messages") {
        if (d.messages.isEmpty()) {
            EmptyNote("No messages yet. Pre-arm failures and warnings from the autopilot appear here.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                d.messages.forEach { m ->
                    Row {
                        Text(
                            formatAge(now - m.timeMs),
                            color = HudTextMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.width(64.dp)
                        )
                        Text(
                            m.text,
                            color = when {
                                m.isError -> HudDanger
                                m.isWarning -> HudWarn
                                else -> HudText
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

// --- Building blocks --------------------------------------------------------

@Composable
private fun DataCard(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(HudSurface)
            .border(1.dp, HudOutline, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = HudAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(title.uppercase(Locale.US), color = HudText, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, fontSize = 13.sp)
        }
        HorizontalDivider(color = HudOutline, modifier = Modifier.padding(vertical = 10.dp))
        content()
    }
}

/** Label/value pairs laid out two per row. */
@Composable
private fun KvGrid(vararg items: Kv) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.toList().chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { KvCell(it, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun KvColumn(vararg items: Kv) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { KvCell(it) }
    }
}

@Composable
private fun KvCell(kv: Kv, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(kv.label, color = HudTextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(96.dp))
        Text(
            kv.value ?: NONE,
            color = if (kv.value == null) HudTextMuted else kv.color,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyNote(text: String) {
    Text(text, color = HudTextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun ChannelBar(channel: Int, pwm: Int) {
    val fraction = ((pwm - 1000) / 1000f).coerceIn(0f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("CH$channel", color = HudTextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.width(40.dp))
        Box(
            Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(HudSurfaceVariant)
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(HudAccent)
            )
        }
        Text("$pwm", color = HudText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.width(44.dp).padding(start = 6.dp))
    }
}

/** Classic attitude ball: sky over ground, rotated by roll and shifted by pitch. */
@Composable
private fun AttitudeBall(pitchRad: Float, rollRad: Float, hasData: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val center = Offset(size.width / 2, size.height / 2)
            val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }
            if (!hasData) {
                drawCircle(HudSurfaceVariant, r, center)
                return@Canvas
            }
            val pitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat()
            val rollDeg = Math.toDegrees(rollRad.toDouble()).toFloat()
            val pxPerDeg = r / 45f
            clipPath(circle) {
                rotate(-rollDeg, center) {
                    val horizonY = center.y + pitchDeg * pxPerDeg
                    drawRect(Color(0xFF2D6CA8), Offset(-size.width, -size.height), Size(size.width * 3, horizonY + size.height))
                    drawRect(Color(0xFF7A4E22), Offset(-size.width, horizonY), Size(size.width * 3, size.height * 2))
                    drawLine(Color.White, Offset(-size.width, horizonY), Offset(size.width * 2, horizonY), 1.5.dp.toPx())
                    for (deg in listOf(-20, -10, 10, 20)) {
                        val y = horizonY - deg * pxPerDeg
                        val w = if (abs(deg) == 10) r * 0.25f else r * 0.4f
                        drawLine(Color.White.copy(alpha = 0.7f), Offset(center.x - w, y), Offset(center.x + w, y), 1.dp.toPx())
                    }
                }
            }
            drawCircle(HudOutline, r, center, style = Stroke(2.dp.toPx()))
            val wing = r * 0.45f
            drawLine(HudAccent, Offset(center.x - wing, center.y), Offset(center.x - r * 0.12f, center.y), 3.dp.toPx())
            drawLine(HudAccent, Offset(center.x + r * 0.12f, center.y), Offset(center.x + wing, center.y), 3.dp.toPx())
            drawCircle(HudAccent, 3.dp.toPx(), center)
        }
        if (!hasData) Text("NO ATT", color = HudTextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Compass rose with a heading needle. */
@Composable
private fun CompassDial(heading: Int, hasData: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val center = Offset(size.width / 2, size.height / 2)
            drawCircle(HudSurfaceVariant, r, center)
            drawCircle(HudOutline, r, center, style = Stroke(2.dp.toPx()))
            if (!hasData) return@Canvas
            // Ticks every 30°, north tick highlighted
            for (deg in 0 until 360 step 30) {
                val a = Math.toRadians(deg.toDouble() - 90)
                val outer = Offset(center.x + (r * 0.92f) * cos(a).toFloat(), center.y + (r * 0.92f) * sin(a).toFloat())
                val inner = Offset(center.x + (r * 0.78f) * cos(a).toFloat(), center.y + (r * 0.78f) * sin(a).toFloat())
                drawLine(if (deg == 0) HudDanger else HudTextMuted, inner, outer, (if (deg % 90 == 0) 2.5f else 1.2f).dp.toPx())
            }
            rotate(heading.toFloat(), center) {
                val needle = Path().apply {
                    moveTo(center.x, center.y - r * 0.7f)
                    lineTo(center.x + r * 0.12f, center.y + r * 0.15f)
                    lineTo(center.x, center.y + r * 0.05f)
                    lineTo(center.x - r * 0.12f, center.y + r * 0.15f)
                    close()
                }
                drawPath(needle, HudAccent)
            }
        }
        if (!hasData) Text("NO HDG", color = HudTextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        else Text("N", color = HudDanger, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
    }
}

@Composable
private fun CapacityDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(if (current > 0) current.toString() else "") }
    val value = text.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudSurface,
        title = { Text("Battery capacity", color = HudText) },
        text = {
            Column {
                Text(
                    "Used to estimate flight time remaining when the autopilot doesn't report it.",
                    color = HudTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(6) },
                    label = { Text("Capacity (mAh)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(value ?: 0) },
                enabled = value != null && value in 100..100_000,
                colors = ButtonDefaults.buttonColors(containerColor = HudAccent, contentColor = HudBackground)
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = HudText) } }
    )
}

// --- Helpers ----------------------------------------------------------------

private fun String?.onlyIf(condition: Boolean): String? = if (condition) this else null

private fun heartbeatAge(d: VehicleDetails, now: Long): String? =
    if (d.lastHeartbeatMs == 0L) null else "%.1f s ago".format((now - d.lastHeartbeatMs).coerceAtLeast(0) / 1000f)

private fun heartbeatColor(d: VehicleDetails, now: Long): Color =
    if (d.lastHeartbeatMs > 0 && now - d.lastHeartbeatMs < HEARTBEAT_TIMEOUT_MS) HudOk else HudDanger

private fun unhealthySensors(d: VehicleDetails): List<String> {
    val present = d.sensorsPresent ?: return emptyList()
    val enabled = d.sensorsEnabled ?: return emptyList()
    val healthy = d.sensorsHealthy ?: return emptyList()
    val failing = present and enabled and healthy.inv()
    return SYS_STATUS_SENSOR_NAMES.filterKeys { failing and it != 0 }.values.toList()
}

private fun dopColor(dop: Float?): Color = when {
    dop == null -> HudText
    dop <= 1.5f -> HudOk
    dop <= 2.5f -> HudWarn
    else -> HudDanger
}

private fun varianceColor(v: Float?): Color = when {
    v == null -> HudText
    v < 0.5f -> HudText
    v < 0.8f -> HudWarn
    else -> HudDanger
}

private fun vibeColor(v: Float?): Color = when {
    v == null || v < 30f -> HudText
    v < 60f -> HudWarn
    else -> HudDanger
}

private fun formatMeters(m: Double): String = if (m < 1000) "${m.roundToInt()} m" else "%.2f km".format(m / 1000)

private fun formatAge(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 60) "${s}s ago" else "${s / 60}m ago"
}

private fun distance(state: DroneState, lat: Double, lon: Double): Double? {
    if (!state.hasPosition) return null
    val dLat = Math.toRadians(lat - state.latitude)
    val dLon = Math.toRadians(lon - state.longitude)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(state.latitude)) * cos(Math.toRadians(lat)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * 6_371_000.0 * atan2(sqrt(a), sqrt(1 - a))
}
