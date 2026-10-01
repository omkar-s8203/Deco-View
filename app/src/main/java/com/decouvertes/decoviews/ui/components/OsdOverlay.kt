package com.decouvertes.decoviews.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.ui.theme.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val NO_VALUE = "---"
private val NoData = HudTextMuted

// OSD text: white monospace with a dark halo so it stays readable over sky and ground alike
private val OsdShadow = Shadow(color = Color.Black, offset = Offset(0f, 0f), blurRadius = 6f)
private val OsdValue = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 17.sp,
    color = HudText,
    shadow = OsdShadow
)
private val OsdUnit = OsdValue.copy(fontSize = 11.sp, color = HudText.copy(alpha = 0.8f))
private val OsdTag = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 9.sp,
    letterSpacing = 1.sp,
    color = HudTextMuted,
    shadow = OsdShadow
)

/**
 * Classic FPV on-screen display drawn over the video, laid out like a flight-controller OSD:
 * distance/altitude/speed/throttle top-left, home arrow top-centre, battery top-right,
 * link status and climb rate at mid-height, GPS bottom-left and mode/heading/compass bottom-right.
 *
 * Always drawn: until telemetry is connected every value shows "---" in grey so the
 * pilot can see the layout and that no data is arriving.
 *
 * The caller positions it inside the area not covered by app controls.
 */
@Composable
fun OsdOverlay(
    droneState: DroneState,
    modifier: Modifier = Modifier,
    bottomLeftReserved: Dp = 0.dp,
    /** Dark plates behind each block: for bright backgrounds such as the full-screen map. */
    plates: Boolean = false
) {
    // Plate modifier (no-op over video, where the text halo is enough)
    val plate: Modifier = if (plates) Modifier.hudGlass(strong = true).padding(horizontal = 8.dp, vertical = 6.dp) else Modifier
    val live = droneState.isConnected
    BoxWithConstraints(modifier = modifier) {
        val compact = maxWidth < 520.dp
        // Mid-left is taken by the raised GPS block when a corner window is shown
        val mavInTopBlock = compact || bottomLeftReserved > 0.dp

        // Top-left: distance to home, altitude, speed, throttle
        Column(
            modifier = Modifier.align(Alignment.TopStart).then(plate),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            OsdRow(Icons.Default.Home, "HOME", droneState.distanceToHome?.takeIf { live }?.let { formatDistance(it) }, "")
            OsdRow(Icons.Default.Height, "ALT", "%.1f".format(droneState.altitude).takeIf { live }, "m")
            OsdRow(Icons.Default.Speed, "SPD", "%.1f".format(droneState.groundSpeed).takeIf { live }, "m/s")
            OsdRow(Icons.Default.Tune, "THR", "${droneState.throttle}".takeIf { live }, "%")
            if (compact) ClimbRate(droneState, live)
        }

        // Top-centre: arrow pointing home relative to where the nose points
        HomeArrow(droneState = droneState, live = live, modifier = Modifier.align(Alignment.TopCenter).then(plate))

        // Top-right: battery and link quality
        Column(
            modifier = Modifier.align(Alignment.TopEnd).then(plate),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val battery = droneState.batteryRemainingPercent
            val batteryColor = when {
                !live -> NoData
                battery in 0..20 -> HudDanger
                battery in 21..40 -> HudWarn
                else -> HudText
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.BatteryChargingFull, null, tint = batteryColor, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (live) "%.2f".format(droneState.batteryVoltage) else NO_VALUE, style = OsdValue.copy(color = batteryColor))
                Text("V", style = OsdUnit)
            }
            if (live && battery >= 0) {
                Text("$battery%", style = OsdValue.copy(fontSize = 13.sp, color = batteryColor))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("RSSI ", style = OsdTag)
                Text(
                    if (live) "${droneState.rssi}" else NO_VALUE,
                    style = OsdValue.copy(fontSize = 13.sp, color = if (!live) NoData else if (droneState.rssi > 30) HudText else HudDanger)
                )
            }
            if (mavInTopBlock) MavStatus(droneState, live)
        }

        // Mid-height: link status (left) and vertical speed (right). On narrow screens these
        // join the top blocks instead, so they don't collide with centered cards.
        if (!mavInTopBlock) MavStatus(droneState, live, Modifier.align(Alignment.CenterStart).then(plate))
        if (!compact) ClimbRate(droneState, live, Modifier.align(Alignment.CenterEnd).then(plate))

        // Bottom: GPS on the left, mode/heading/compass on the right.
        // On narrow (portrait) screens the compass goes on its own row above the GPS block.
        if (compact) {
            Column(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = bottomLeftReserved).then(plate),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ModeAndHeading(droneState, live, Modifier.align(Alignment.End))
                CompassTape(heading = droneState.heading, live = live, modifier = Modifier.fillMaxWidth().height(30.dp))
                GpsBlock(droneState, live)
            }
        } else {
            GpsBlock(droneState, live, Modifier.align(Alignment.BottomStart).padding(bottom = bottomLeftReserved).then(plate))
            Column(
                modifier = Modifier.align(Alignment.BottomEnd).then(plate),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeAndHeading(droneState, live)
                CompassTape(heading = droneState.heading, live = live, modifier = Modifier.width(240.dp).height(30.dp))
            }
        }
    }
}

@Composable
private fun MavStatus(droneState: DroneState, live: Boolean, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("MAV ", style = OsdTag)
        Box(
            Modifier
                .size(10.dp)
                .background(
                    when {
                        !live -> HudDanger
                        droneState.hasHeartbeat -> HudOk
                        else -> HudWarn
                    },
                    CircleShape
                )
        )
    }
}

@Composable
private fun ClimbRate(droneState: DroneState, live: Boolean, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val climb = droneState.climbRate
        Text("VS  ", style = OsdTag)
        Text(if (live) "%+.1f".format(climb) else NO_VALUE, style = if (live) OsdValue else OsdValue.copy(color = NoData))
        if (live) Text("m/s", style = OsdUnit)
        Icon(
            when {
                live && climb > 0.2f -> Icons.Default.ArrowUpward
                live && climb < -0.2f -> Icons.Default.ArrowDownward
                else -> Icons.Default.UnfoldMore
            },
            contentDescription = "Vertical speed",
            tint = if (live) HudText else NoData,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun OsdRow(icon: ImageVector, tag: String, value: String?, unit: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (value != null) HudText else NoData, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(tag, style = OsdTag, modifier = Modifier.width(32.dp))
        Text(value ?: NO_VALUE, style = if (value != null) OsdValue else OsdValue.copy(color = NoData))
        if (unit.isNotEmpty() && value != null) Text(unit, style = OsdUnit)
    }
}

@Composable
private fun HomeArrow(droneState: DroneState, live: Boolean, modifier: Modifier = Modifier) {
    val bearing = droneState.bearingToHome?.takeIf { live }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (bearing == null) {
            Icon(Icons.Default.Home, contentDescription = null, tint = HudTextMuted, modifier = Modifier.size(22.dp))
            Text("NO HOME", style = OsdTag)
        } else {
            // Angle to turn to face home: 0 = straight ahead, positive = turn right
            val relative = ((bearing - droneState.heading + 540) % 360) - 180
            Icon(
                Icons.Default.Navigation,
                contentDescription = "Direction to home",
                tint = HudAccent,
                modifier = Modifier
                    .size(30.dp)
                    .rotate(relative.toFloat())
                    
            )
            Text("${abs(relative).roundToInt()}°${if (relative > 1) "R" else if (relative < -1) "L" else ""}", style = OsdValue.copy(fontSize = 13.sp))
        }
    }
}

@Composable
private fun GpsBlock(droneState: DroneState, live: Boolean, modifier: Modifier = Modifier) {
    val fixColor = when {
        !live -> NoData
        droneState.gpsFixType >= 3 && droneState.satelliteCount >= 6 -> HudText
        droneState.gpsFixType >= 2 -> HudWarn
        else -> HudDanger
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.SatelliteAlt, null, tint = fixColor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (live) "${droneState.satelliteCount}" else NO_VALUE, style = OsdValue.copy(color = fixColor))
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    !live -> ""
                    droneState.gpsFixType >= 3 -> "3D"
                    droneState.gpsFixType == 2 -> "2D"
                    else -> "NO FIX"
                },
                style = OsdTag.copy(color = fixColor)
            )
        }
        Row {
            Text("LAT ", style = OsdTag, modifier = Modifier.align(Alignment.CenterVertically))
            val has = live && droneState.hasPosition
            Text(if (has) "%.6f".format(Locale.US, droneState.latitude) else NO_VALUE, style = OsdValue.copy(fontSize = 14.sp, color = if (has) HudText else NoData))
        }
        Row {
            Text("LON ", style = OsdTag, modifier = Modifier.align(Alignment.CenterVertically))
            val has = live && droneState.hasPosition
            Text(if (has) "%.6f".format(Locale.US, droneState.longitude) else NO_VALUE, style = OsdValue.copy(fontSize = 14.sp, color = if (has) HudText else NoData))
        }
    }
}

@Composable
private fun ModeAndHeading(droneState: DroneState, live: Boolean, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("MODE ", style = OsdTag)
        val hasMode = live && droneState.hasHeartbeat
        Text(if (hasMode) droneState.flightMode else NO_VALUE, style = OsdValue.copy(color = if (hasMode) HudWarn else NoData))
        Spacer(Modifier.width(14.dp))
        Text("HDG ", style = OsdTag)
        Text(if (live) "%03d°".format(droneState.heading) else NO_VALUE, style = if (live) OsdValue else OsdValue.copy(color = NoData))
    }
}

/** Scrolling heading tape: ±60° visible, ticks every 15°, cardinal letters every 45°. */
@Composable
fun CompassTape(heading: Int, modifier: Modifier = Modifier, live: Boolean = true) {
    val measurer = rememberTextMeasurer()
    val labelStyle = remember { OsdValue.copy(fontSize = 12.sp) }
    val labels = remember { mapOf(0 to "N", 45 to "NE", 90 to "E", 135 to "SE", 180 to "S", 225 to "SW", 270 to "W", 315 to "NW") }

    Canvas(modifier = modifier.alpha(if (live) 1f else 0.4f)) {
        val visibleRange = 120f
        val pxPerDeg = size.width / visibleRange
        val centerX = size.width / 2
        val baseY = size.height * 0.45f
        val stroke = 1.5.dp.toPx()
        val shadow = Color.Black.copy(alpha = 0.6f)

        clipRect {
            // Base line
            drawLine(shadow, Offset(0f, baseY), Offset(size.width, baseY), stroke * 3)
            drawLine(HudText, Offset(0f, baseY), Offset(size.width, baseY), stroke)

            val first = ((heading - visibleRange / 2) / 15f).toInt() * 15 - 15
            var deg = first
            while (deg <= heading + visibleRange / 2 + 15) {
                val x = centerX + (deg - heading) * pxPerDeg
                val norm = ((deg % 360) + 360) % 360
                val label = labels[norm]
                if (label != null) {
                    val layout = measurer.measure(label, labelStyle)
                    drawText(
                        layout,
                        topLeft = Offset(x - layout.size.width / 2f, baseY + 2.dp.toPx())
                    )
                    drawLine(HudText, Offset(x, baseY - 5.dp.toPx()), Offset(x, baseY), stroke)
                } else {
                    drawLine(HudText, Offset(x, baseY - 3.dp.toPx()), Offset(x, baseY), stroke)
                }
                deg += 15
            }
        }

        // Centre marker (current heading)
        val marker = Path().apply {
            moveTo(centerX - 6.dp.toPx(), 0f)
            lineTo(centerX + 6.dp.toPx(), 0f)
            lineTo(centerX, baseY - 1.dp.toPx())
            close()
        }
        drawPath(marker, HudAccent)
    }
}

private fun formatDistance(meters: Double): String =
    if (meters < 1000) "${meters.roundToInt()}m" else "%.2fkm".format(meters / 1000)

