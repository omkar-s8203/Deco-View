package com.decouvertes.decoviews.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.decouvertes.decoviews.ui.theme.*
import kotlinx.coroutines.launch

private val GlassShape = RoundedCornerShape(12.dp)

/** Height shared by every pill/chip in the HUD top bar so the row lines up. */
val HudControlHeight = 40.dp

/**
 * Safe-area padding with the same left and right margin. A display cutout only on one
 * side would otherwise push content off-center in landscape.
 */
@Composable
fun rememberSymmetricSafePadding(): PaddingValues {
    val insets = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return with(density) {
        val horizontal = maxOf(insets.getLeft(this, direction), insets.getRight(this, direction)).toDp()
        PaddingValues(
            start = horizontal,
            end = horizontal,
            top = insets.getTop(this).toDp(),
            bottom = insets.getBottom(this).toDp()
        )
    }
}

/** Translucent rounded container used for every overlay drawn on the video. */
fun Modifier.hudGlass(shape: androidx.compose.ui.graphics.Shape = GlassShape, strong: Boolean = false): Modifier =
    this
        .clip(shape)
        .background(if (strong) HudGlassStrong else HudGlass)
        .border(1.dp, HudGlassBorder, shape)

/** Circular icon button with an optional caption underneath. */
@Composable
fun HudIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    dimmed: Boolean = false, // looks unavailable but still clickable, so a tap can explain why
    active: Boolean = false,
    activeColor: Color = HudAccent,
    activeTint: Color = HudBackground,
    size: Dp = 48.dp
) {
    Column(
        modifier = modifier.alpha(if (enabled && !dimmed) 1f else 0.4f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = if (active) activeColor else HudGlass,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (active) activeColor else HudGlassBorder
            ),
            modifier = Modifier.size(size)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = description,
                    tint = if (active) activeTint else HudText,
                    modifier = Modifier.size(size * 0.5f)
                )
            }
        }
        if (label != null) {
            Text(label, style = HudLabel, color = HudText, textAlign = TextAlign.Center)
        }
    }
}

/** Small pill showing an icon + value, tinted by status. */
@Composable
fun StatusChip(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    color: Color = HudText,
    loading: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(50)
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .heightIn(min = HudControlHeight)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (loading) {
                CircularProgressIndicator(color = color, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            } else {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            }
            Text(text, style = HudValueSmall, color = color, maxLines = 1)
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = HudGlass,
            border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.5f)),
            modifier = modifier
        ) { content() }
    } else {
        Box(modifier = modifier.hudGlass(shape)) { content() }
    }
}

/** Large labelled telemetry value (e.g. ALT 12.4 m). */
@Composable
fun TelemetryTile(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    color: Color = HudText
) {
    Column(
        modifier = modifier
            .hudGlass()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .widthIn(min = 72.dp)
    ) {
        Text(label, style = HudLabel, color = HudTextMuted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = HudValueLarge, color = color)
            Spacer(Modifier.width(3.dp))
            Text(unit, style = HudValueSmall, color = HudTextMuted, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

/** Blinking red dot + elapsed time shown while recording. */
@Composable
fun RecordingIndicator(elapsedSeconds: Long, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "rec")
    val dotAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "recDot"
    )
    Row(
        modifier = modifier
            .hudGlass(RoundedCornerShape(50))
            .heightIn(min = HudControlHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .background(HudDanger, CircleShape)
        )
        Text(
            "REC %02d:%02d".format(elapsedSeconds / 60, elapsedSeconds % 60),
            style = HudValueSmall,
            color = HudText
        )
    }
}

/**
 * Button that fires only after being held for [holdMillis], with a progress ring
 * as feedback. Used for safety-critical actions such as arming the motors.
 */
@Composable
fun HoldToConfirmButton(
    onConfirmed: () -> Unit,
    icon: ImageVector,
    label: String,
    description: String,
    color: Color,
    modifier: Modifier = Modifier,
    holdMillis: Int = 1000,
    size: Dp = 60.dp
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val currentOnConfirmed by rememberUpdatedState(onConfirmed)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .semantics {
                    role = Role.Button
                    contentDescription = "$description (press and hold)"
                }
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val job = scope.launch {
                            progress.animateTo(1f, tween(holdMillis, easing = LinearEasing))
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnConfirmed()
                        }
                        tryAwaitRelease()
                        job.cancel()
                        scope.launch { progress.animateTo(0f, tween(200)) }
                    })
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 3.dp.toPx()
                drawCircle(color = color.copy(alpha = 0.35f))
                drawCircle(color = color, style = Stroke(width = 1.dp.toPx()))
                if (progress.value > 0f) {
                    drawArc(
                        color = HudText,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.value,
                        useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(
                            this.size.width - stroke,
                            this.size.height - stroke
                        ),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Icon(icon, contentDescription = null, tint = HudText, modifier = Modifier.size(size * 0.45f))
        }
        Text(label, style = HudLabel, color = color)
        Text("HOLD", style = HudLabel, color = HudTextMuted)
    }
}

/**
 * Artificial horizon in FPV OSD style: a fixed aircraft reticle, pitch-scale rails
 * on both sides, and a horizon line that moves with pitch and rotates with roll.
 * Angles are in radians.
 */
@Composable
fun AttitudeIndicator(
    pitchRad: Float,
    rollRad: Float,
    modifier: Modifier = Modifier,
    showHorizon: Boolean = true
) {
    val lineColor = HudText.copy(alpha = 0.85f)
    val reticleColor = HudWarn

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val pxPerDeg = size.height / 60f // ±30° visible
        val pitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat()
        val rollDeg = Math.toDegrees(rollRad.toDouble()).toFloat()
        val stroke = 1.5.dp.toPx()

        if (showHorizon) {
            val shadow = Color.Black.copy(alpha = 0.55f)
            val railX = size.width * 0.42f
            clipRect {
                rotate(degrees = -rollDeg, pivot = center) {
                    // Pitch scale rails on both sides (OSD style): tick every 5°, long tick every 10°
                    for (deg in -30..30 step 5) {
                        if (deg == 0) continue
                        val y = center.y - deg * pxPerDeg
                        val w = (if (deg % 10 == 0) 7.dp else 4.dp).toPx()
                        for (x in listOf(center.x - railX, center.x + railX)) {
                            drawLine(shadow, Offset(x - w - 1, y), Offset(x + w + 1, y), stroke * 3)
                            drawLine(lineColor, Offset(x - w, y), Offset(x + w, y), stroke)
                        }
                    }

                    // Horizon line between the rails, moving with pitch, with arrow tips at both ends
                    translate(top = pitchDeg * pxPerDeg) {
                        val left = Offset(center.x - railX, center.y)
                        val right = Offset(center.x + railX, center.y)
                        drawLine(shadow, left, right, stroke * 3.5f)
                        drawLine(HudText, left, right, stroke * 1.3f)
                        val tip = 7.dp.toPx()
                        val leftTip = Path().apply {
                            moveTo(left.x, left.y - tip / 1.4f); lineTo(left.x + tip, left.y); lineTo(left.x, left.y + tip / 1.4f); close()
                        }
                        val rightTip = Path().apply {
                            moveTo(right.x, right.y - tip / 1.4f); lineTo(right.x - tip, right.y); lineTo(right.x, right.y + tip / 1.4f); close()
                        }
                        drawPath(leftTip, HudText)
                        drawPath(rightTip, HudText)
                    }
                }
            }
        }

        // Fixed aircraft reticle
        val wing = 18.dp.toPx()
        val inner = 6.dp.toPx()
        drawLine(reticleColor, Offset(center.x - wing, center.y), Offset(center.x - inner, center.y), stroke * 1.5f, StrokeCap.Round)
        drawLine(reticleColor, Offset(center.x + inner, center.y), Offset(center.x + wing, center.y), stroke * 1.5f, StrokeCap.Round)
        drawCircle(reticleColor, radius = 2.dp.toPx(), center = center)
    }
}

// --- Feedback messages ------------------------------------------------------

enum class HudMessageKind(val color: Color, val icon: ImageVector) {
    INFO(HudAccent, Icons.Default.Info),
    SUCCESS(HudOk, Icons.Default.CheckCircle),
    WARNING(HudWarn, Icons.Default.Warning),
    ERROR(HudDanger, Icons.Default.Error)
}

/** A short-lived message shown over the HUD. [id] makes repeated identical messages restart the timer. */
data class HudMessage(
    val text: String,
    val kind: HudMessageKind = HudMessageKind.INFO,
    val id: Long = System.nanoTime()
)

@Composable
fun HudToast(message: HudMessage, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .hudGlass(RoundedCornerShape(50), strong = true)
            .border(1.dp, message.kind.color.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(message.kind.icon, contentDescription = null, tint = message.kind.color, modifier = Modifier.size(18.dp))
        Text(message.text, color = HudText, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Persistent full-width alert for conditions the pilot must act on (e.g. low battery). */
@Composable
fun WarningBanner(text: String, color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "warn")
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "warnPulse"
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = pulse))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(text, color = Color.White, style = HudValueSmall)
    }
}

/** Themed confirmation dialog for actions that affect the aircraft. */
@Composable
fun HudConfirmDialog(
    icon: ImageVector,
    title: String,
    message: String,
    confirmLabel: String,
    confirmColor: Color,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudSurface,
        icon = { Icon(icon, contentDescription = null, tint = confirmColor) },
        title = { Text(title, color = HudText, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = HudTextMuted, textAlign = TextAlign.Center) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = confirmColor, contentColor = HudBackground)
            ) { Text(confirmLabel, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = HudText) }
        }
    )
}
