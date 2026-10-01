package com.decouvertes.decoviews.ui.mission

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decouvertes.decoviews.terrain.TERRAIN_ATTRIBUTION
import com.decouvertes.decoviews.terrain.TerrainProfile
import com.decouvertes.decoviews.ui.theme.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private val TerrainTop = Color(0xFFB08A55)
private val TerrainBottom = Color(0xFF3B2C1A)
private val TerrainEdge = Color(0xFFD9B27A)

/**
 * Panel under the mission map: terrain elevation along the flight path vs. the planned
 * altitude, with the pilot's safety margin, low-clearance warnings and a draggable cursor.
 */
@Composable
fun TerrainPanel(
    state: TerrainState,
    safetyMargin: Float,
    onSafetyMarginChange: (Float) -> Unit,
    cursorIndex: Int?,
    onCursorChange: (Int?) -> Unit,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    graphHeight: androidx.compose.ui.unit.Dp = 170.dp,
    autoFixing: Boolean = false,
    autoFixResult: AutoFixOutcome? = null,
    onAutoFix: () -> Unit = {},
    onUndoAutoFix: () -> Unit = {},
    onDismissAutoFix: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(HudSurface)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
    ) {
        // Header: title, verdict, expand/close
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Terrain, null, tint = HudAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("TERRAIN PROFILE", color = HudText, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(10.dp))
            (state as? TerrainState.Ready)?.let { Verdict(it.profile) }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggleExpanded, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (expanded) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                    contentDescription = if (expanded) "Smaller graph" else "Larger graph",
                    tint = HudText, modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, "Hide terrain profile", tint = HudText, modifier = Modifier.size(18.dp))
            }
        }

        when (state) {
            TerrainState.Empty -> Message("Add waypoints on the map to see the terrain under the flight path.")
            TerrainState.TooLong -> Message("The path is over 100 km long, too long for a drone terrain profile. Check the waypoints.")
            TerrainState.Loading -> Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = HudAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("Loading terrain…", color = HudTextMuted, fontSize = 13.sp)
            }
            TerrainState.Unavailable -> Row(verticalAlignment = Alignment.CenterVertically) {
                Message("Terrain data unavailable. Connect to the internet once to download it for this area; it is then saved for offline use.", Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("Retry", color = HudAccent) }
            }
            is TerrainState.Ready -> {
                val profile = state.profile
                autoFixResult?.let { AutoFixBanner(it, onUndoAutoFix, onDismissAutoFix) }
                CursorReadout(profile, cursorIndex)
                TerrainGraph(
                    profile = profile,
                    cursorIndex = cursorIndex,
                    onCursorChange = onCursorChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                        .then(if (expanded) Modifier.weight(1f, fill = true) else Modifier.height(graphHeight))
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                    Text("Safety margin", color = HudTextMuted, fontSize = 11.sp)
                    IconButton(onClick = { onSafetyMarginChange(safetyMargin - 5f) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Remove, "Lower safety margin", tint = HudText, modifier = Modifier.size(16.dp))
                    }
                    Text("${safetyMargin.roundToInt()} m", color = HudWarn, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    IconButton(onClick = { onSafetyMarginChange(safetyMargin + 5f) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, "Raise safety margin", tint = HudText, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    AutoFixButton(danger = profile.dangerCount > 0, busy = autoFixing, onClick = onAutoFix)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Legend(TerrainTop, "Ground")
                    Legend(HudAccent, "Flight path")
                    Legend(HudWarn, "Margin")
                    Spacer(Modifier.weight(1f))
                    Text(TERRAIN_ATTRIBUTION, color = HudTextMuted.copy(alpha = 0.7f), fontSize = 9.sp, maxLines = 1, modifier = Modifier.padding(end = 8.dp))
                }
            }
        }
    }
}

/** Red "AUTO-FIX" when the route is too low somewhere; a quieter "ADJUST" otherwise. */
@Composable
private fun AutoFixButton(danger: Boolean, busy: Boolean, onClick: () -> Unit) {
    val color = if (danger) HudDanger else HudAccent
    Surface(
        onClick = onClick,
        enabled = !busy,
        shape = RoundedCornerShape(50),
        color = if (danger) HudDanger else HudSurfaceVariant,
        border = androidx.compose.foundation.BorderStroke(1.dp, color)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (busy) {
                CircularProgressIndicator(color = if (danger) HudText else HudAccent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            } else {
                Icon(Icons.Default.AutoFixHigh, null, tint = if (danger) HudText else HudAccent, modifier = Modifier.size(16.dp))
            }
            Text(
                if (busy) "FIXING…" else if (danger) "AUTO-FIX" else "ADJUST",
                color = if (danger) HudText else HudAccent,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun AutoFixBanner(outcome: AutoFixOutcome, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val color = when {
        !outcome.success -> HudDanger
        outcome.overHeightLimit -> HudWarn
        else -> HudOk
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp, top = 2.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (outcome.success) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(outcome.message, color = HudText, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        if (outcome.canUndo) {
            TextButton(onClick = onUndo) { Text("UNDO", color = HudAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Close, "Dismiss", tint = HudTextMuted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun Verdict(profile: TerrainProfile) {
    val lowest = profile.lowest
    val (text, color) = when {
        lowest == null -> "No cruise legs" to HudTextMuted
        profile.collides -> "HITS TERRAIN" to HudDanger
        profile.dangerCount > 0 -> "Min clearance ${lowest.clearance.roundToInt()} m • below margin" to HudWarn
        else -> "Min clearance ${lowest.clearance.roundToInt()} m" to HudOk
    }
    Text(
        text,
        color = if (color == HudTextMuted) color else HudBackground,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (color == HudTextMuted) Color.Transparent else color)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun CursorReadout(profile: TerrainProfile, cursorIndex: Int?) {
    val s = cursorIndex?.let { profile.samples.getOrNull(it) }
    val text = if (s == null) {
        "Total ${formatDistance(profile.totalDistance)} • home ground ${profile.homeElevationAmsl.roundToInt()} m AMSL • drag graph to inspect"
    } else {
        "${formatDistance(s.distance)}  •  ground ${s.terrain.roundToInt()} m  •  drone ${s.plan.roundToInt()} m  •  clearance ${s.clearance.roundToInt()} m" +
            "  (${(s.terrain + profile.homeElevationAmsl).roundToInt()} m AMSL ground)"
    }
    val danger = s != null && profile.isDanger(s)
    Text(
        text,
        color = if (danger) HudDanger else HudTextMuted,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        maxLines = 2,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 10.dp)) {
        Box(Modifier.size(width = 12.dp, height = 3.dp).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, color = HudTextMuted, fontSize = 10.sp)
    }
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, color = HudTextMuted, fontSize = 12.sp, modifier = modifier.padding(vertical = 16.dp))
}

/**
 * The elevation chart. Heights are relative to home ground (same frame as the mission
 * altitudes). Tap or drag to move the cursor; the parent can mirror it on the map.
 */
@Composable
fun TerrainGraph(
    profile: TerrainProfile,
    cursorIndex: Int?,
    onCursorChange: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = remember { TextStyle(color = HudTextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
    val markStyle = remember { TextStyle(color = HudBackground, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
    val currentOnCursor by rememberUpdatedState(onCursorChange)
    val samples = profile.samples

    // Vertical range covering ground, flight path and margin line
    val (yMin, yMax) = remember(profile) {
        val lo = min(samples.minOf { it.terrain }, samples.minOf { it.plan })
        val hi = max(samples.maxOf { it.terrain + profile.minClearanceThreshold }, samples.maxOf { it.plan })
        val pad = max(5.0, (hi - lo) * 0.08)
        (lo - pad) to (hi + pad)
    }

    Canvas(
        modifier = modifier
            .pointerInput(profile) {
                fun indexAt(x: Float): Int {
                    val left = 46.dp.toPx()
                    val right = size.width - 8.dp.toPx()
                    val d = ((x - left) / (right - left)).coerceIn(0f, 1f) * profile.totalDistance
                    return nearestIndex(samples, d)
                }
                detectTapGestures { currentOnCursor(indexAt(it.x)) }
            }
            .pointerInput(profile) {
                val left = 46.dp.toPx()
                detectDragGestures { change, _ ->
                    val right = size.width - 8.dp.toPx()
                    val d = ((change.position.x - left) / (right - left)).coerceIn(0f, 1f) * profile.totalDistance
                    currentOnCursor(nearestIndex(samples, d))
                }
            }
    ) {
        val left = 46.dp.toPx()
        val right = size.width - 8.dp.toPx()
        val top = 16.dp.toPx()
        val bottom = size.height - 16.dp.toPx()
        if (right <= left || bottom <= top || samples.size < 2) return@Canvas

        val total = max(profile.totalDistance, 1.0)
        fun x(d: Double) = (left + (d / total) * (right - left)).toFloat()
        fun y(h: Double) = (bottom - (h - yMin) / (yMax - yMin) * (bottom - top)).toFloat()

        // Grid + height labels
        val hStep = niceStep((yMax - yMin) / 4)
        var h = ceil(yMin / hStep) * hStep
        while (h <= yMax) {
            val yy = y(h)
            drawLine(HudOutline, Offset(left, yy), Offset(right, yy), 1f)
            val label = measurer.measure("${h.roundToInt()} m", labelStyle)
            drawText(label, topLeft = Offset(left - label.size.width - 4.dp.toPx(), yy - label.size.height / 2f))
            h += hStep
        }
        // Distance labels: as many as fit (about one per 72 dp) so they never overlap
        val maxTicks = max(2, ((right - left) / 72.dp.toPx()).toInt())
        val dStep = niceStep(total / maxTicks)
        var d = 0.0
        while (d <= total + 0.001) {
            val xx = x(d)
            drawLine(HudOutline, Offset(xx, bottom), Offset(xx, bottom + 3.dp.toPx()), 1f)
            val label = measurer.measure(axisDistance(d, dStep), labelStyle)
            drawText(label, topLeft = Offset((xx - label.size.width / 2f).coerceIn(left - 10f, size.width - label.size.width.toFloat()), bottom + 3.dp.toPx()))
            d += dStep
        }

        // Low-clearance zones (behind everything)
        var runStart: Double? = null
        samples.forEachIndexed { i, s ->
            val danger = profile.isDanger(s)
            if (danger && runStart == null) runStart = s.distance
            if ((!danger || i == samples.lastIndex) && runStart != null) {
                val end = if (danger) s.distance else samples[i - 1].distance
                val x0 = x(runStart!!)
                drawRect(HudDanger.copy(alpha = 0.18f), Offset(x0, top), Size(max(2f, x(end) - x0), bottom - top))
                runStart = null
            }
        }

        // Ground
        val ground = Path().apply {
            moveTo(x(samples.first().distance), bottom)
            samples.forEach { lineTo(x(it.distance), y(it.terrain)) }
            lineTo(x(samples.last().distance), bottom)
            close()
        }
        drawPath(ground, Brush.verticalGradient(listOf(TerrainTop, TerrainBottom), startY = top, endY = bottom))
        drawPolyline(samples.map { Offset(x(it.distance), y(it.terrain)) }, TerrainEdge, 1.5.dp.toPx())

        // Safety margin above the ground
        drawPolyline(
            samples.map { Offset(x(it.distance), y(it.terrain + profile.minClearanceThreshold)) },
            HudWarn.copy(alpha = 0.8f), 1.dp.toPx(),
            PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        )

        // Waypoint markers: labels only where they fit (dense terrain-following missions
        // would otherwise smear into one bar); guide lines only when there are few
        val markDash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        val showLines = profile.marks.size <= 30
        var lastLabelRight = Float.NEGATIVE_INFINITY
        profile.marks.forEachIndexed { i, m ->
            val xx = x(m.distance)
            if (showLines) {
                drawLine(HudTextMuted.copy(alpha = 0.6f), Offset(xx, top), Offset(xx, bottom), 1f, pathEffect = markDash)
            } else {
                drawLine(HudTextMuted.copy(alpha = 0.6f), Offset(xx, top), Offset(xx, top + 4.dp.toPx()), 1f)
            }
            val label = measurer.measure(m.label, markStyle)
            val w = max(label.size.width + 8.dp.toPx(), 16.dp.toPx())
            val isEnd = i == profile.marks.lastIndex
            val fits = xx - w / 2 > lastLabelRight + 2.dp.toPx()
            if (fits || isEnd) {
                if (isEnd && !fits) return@forEachIndexed // never overlap the previous label
                drawRoundRect(
                    if (m.label == "H") HudOk else HudAccent,
                    topLeft = Offset(xx - w / 2, 0f),
                    size = Size(w, 14.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(7.dp.toPx())
                )
                drawText(label, topLeft = Offset(xx - label.size.width / 2f, (14.dp.toPx() - label.size.height) / 2f))
                lastLabelRight = xx + w / 2
            }
        }

        // Planned flight path, red where it's too close to (or through) the ground
        for (i in 0 until samples.lastIndex) {
            val a = samples[i]
            val b = samples[i + 1]
            val color = if (profile.isDanger(a) || profile.isDanger(b)) HudDanger else HudAccent
            drawLine(color, Offset(x(a.distance), y(a.plan)), Offset(x(b.distance), y(b.plan)), 2.5.dp.toPx(), StrokeCap.Round)
        }

        // Lowest point marker
        profile.lowest?.let { low ->
            drawCircle(if (profile.isDanger(low)) HudDanger else HudOk, 4.dp.toPx(), Offset(x(low.distance), y(low.plan)))
        }

        // Cursor
        cursorIndex?.let { samples.getOrNull(it) }?.let { s ->
            val xx = x(s.distance)
            drawLine(HudText, Offset(xx, top), Offset(xx, bottom), 1.dp.toPx())
            drawCircle(TerrainEdge, 4.dp.toPx(), Offset(xx, y(s.terrain)))
            drawCircle(if (profile.isDanger(s)) HudDanger else HudAccent, 4.dp.toPx(), Offset(xx, y(s.plan)))
            drawLine(HudText.copy(alpha = 0.5f), Offset(xx, y(s.plan)), Offset(xx, y(s.terrain)), 2.dp.toPx())
        }
    }
}

private fun DrawScope.drawPolyline(points: List<Offset>, color: Color, width: Float, effect: PathEffect? = null) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(path, color, style = Stroke(width = width, pathEffect = effect))
}

/** Index of the sample closest to [distance] (samples are sorted by distance). */
private fun nearestIndex(samples: List<TerrainProfile.Sample>, distance: Double): Int {
    var lo = 0
    var hi = samples.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (samples[mid].distance < distance) lo = mid + 1 else hi = mid
    }
    return if (lo > 0 && abs(samples[lo - 1].distance - distance) < abs(samples[lo].distance - distance)) lo - 1 else lo
}

/** 1, 2, 5 × 10^n step close to [raw]. */
private fun niceStep(raw: Double): Double {
    if (raw <= 0) return 1.0
    val exp = 10.0.pow(floor(log10(raw)))
    val f = raw / exp
    return exp * when {
        f < 1.5 -> 1.0
        f < 3.5 -> 2.0
        f < 7.5 -> 5.0
        else -> 10.0
    }
}

/** Axis label with no more decimals than the tick spacing needs ("1.5 km", "2 km", "250 m"). */
private fun axisDistance(m: Double, step: Double): String = when {
    step >= 1000 -> "${(m / 1000).roundToInt()} km"
    m >= 1000 -> "%.1f km".format(m / 1000)
    else -> "${m.roundToInt()} m"
}

private fun formatDistance(m: Double): String =
    if (m < 1000) "${m.roundToInt()} m" else "%.2f km".format(m / 1000)
