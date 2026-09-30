package com.decouvertes.decoviews.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decouvertes.decoviews.model.ACCEL_CAL_FAILED
import com.decouvertes.decoviews.model.ACCEL_CAL_POSITIONS
import com.decouvertes.decoviews.model.ACCEL_CAL_SUCCESS
import com.decouvertes.decoviews.model.CalibrationState
import com.decouvertes.decoviews.model.CommandResult
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.VehicleDetails
import com.decouvertes.decoviews.telemetry.VehicleModeMapper
import com.decouvertes.decoviews.ui.components.*
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel
import com.decouvertes.decoviews.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Commands the app sends automatically (home position, firmware info); their replies aren't shown. */
private val BACKGROUND_COMMANDS = setOf(410, 511, 512, 520)

/** A command that needs the pilot's confirmation before it is sent. */
private data class PendingCommand(
    val icon: ImageVector,
    val title: String,
    val message: String,
    val confirmLabel: String,
    val color: Color,
    val action: () -> Unit
)

/**
 * Control tab of the Vehicle screen: flight modes, flight actions, motor test,
 * sensor calibrations and system commands. Every command's COMMAND_ACK reply is
 * shown as feedback.
 */
@Composable
fun DroneControlContent(droneState: DroneState, details: VehicleDetails, vm: MavlinkViewModel) {
    val calibration by vm.calibration.collectAsState()
    val linked = droneState.isConnected
    val armed = droneState.isArmed

    var pending by remember { mutableStateOf<PendingCommand?>(null) }
    fun confirm(icon: ImageVector, title: String, message: String, label: String, color: Color, action: () -> Unit) {
        pending = PendingCommand(icon, title, message, label, color, action)
    }

    // Latest autopilot reply
    var lastResult by remember { mutableStateOf<CommandResult?>(null) }
    var resultVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.commandResults.collect {
            if (it.commandId in BACKGROUND_COMMANDS) return@collect
            lastResult = it
            resultVisible = true
        }
    }
    LaunchedEffect(lastResult) {
        if (lastResult != null) {
            delay(3500)
            resultVisible = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(340.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 80.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalItemSpacing = 12.dp,
            modifier = Modifier.fillMaxSize()
        ) {
            item(span = StaggeredGridItemSpan.FullLine) {
                StatusStrip(droneState, details)
            }
            item(span = StaggeredGridItemSpan.FullLine) {
                FlightModesCard(droneState, details, linked) { id, name ->
                    if (armed) {
                        confirm(Icons.Default.SwapHoriz, "Switch to $name?", "The drone is armed. It will change flight mode immediately.", "SWITCH", HudAccent) {
                            vm.setMode(id)
                        }
                    } else {
                        vm.setMode(id)
                    }
                }
            }
            item {
                FlightActionsCard(droneState, details, linked, vm, ::confirm)
            }
            item {
                MotorTestCard(linked, armed, vm)
            }
            item {
                CalibrationCard(linked, armed, calibration, vm)
            }
            item {
                SystemCard(linked, armed) {
                    confirm(
                        Icons.Default.RestartAlt, "Reboot autopilot?",
                        "The flight controller restarts and the telemetry link drops for a few seconds.",
                        "REBOOT", HudWarn
                    ) { vm.rebootAutopilot() }
                }
            }
        }

        AnimatedVisibility(
            visible = resultVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        ) {
            lastResult?.let { r ->
                HudToast(
                    HudMessage(
                        "${commandLabel(r.commandId)}: ${r.resultLabel}",
                        when {
                            r.accepted -> HudMessageKind.SUCCESS
                            r.inProgress -> HudMessageKind.INFO
                            else -> HudMessageKind.ERROR
                        }
                    )
                )
            }
        }
    }

    pending?.let { p ->
        HudConfirmDialog(
            icon = p.icon,
            title = p.title,
            message = p.message,
            confirmLabel = p.confirmLabel,
            confirmColor = p.color,
            onConfirm = {
                pending = null
                p.action()
            },
            onDismiss = { pending = null }
        )
    }
}

// --- Sections -------------------------------------------------------------------

@Composable
private fun StatusStrip(state: DroneState, details: VehicleDetails) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(
                icon = if (state.isArmed) Icons.Default.LockOpen else Icons.Default.Lock,
                text = if (!state.isConnected) "--" else if (state.isArmed) "ARMED" else "DISARMED",
                color = if (state.isArmed) HudDanger else HudText
            )
            StatusChip(
                icon = Icons.Default.Navigation,
                text = if (state.isConnected && state.hasHeartbeat) state.flightMode else "--",
                color = HudWarn
            )
            StatusChip(
                icon = Icons.Default.BatteryFull,
                text = if (state.isConnected) "%.1fV".format(state.batteryVoltage) else "--",
                color = HudText
            )
        }
        // Surface the newest autopilot message: calibration results, pre-arm failures, etc.
        val latest = details.messages.firstOrNull()?.takeIf { System.currentTimeMillis() - it.timeMs < 60_000 }
        if (state.isConnected && latest != null) {
            Text(
                latest.text,
                color = when {
                    latest.isError -> HudDanger
                    latest.isWarning -> HudWarn
                    else -> HudTextMuted
                },
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightModesCard(state: DroneState, details: VehicleDetails, linked: Boolean, onSelect: (Int, String) -> Unit) {
    DataCard(Icons.Default.Navigation, "Flight modes") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VehicleModeMapper.selectableModes(details.mavType).forEach { (id, name) ->
                val current = linked && state.hasHeartbeat && state.flightMode == name
                Surface(
                    onClick = { onSelect(id, name) },
                    enabled = linked && !current,
                    shape = RoundedCornerShape(50),
                    color = if (current) HudAccent else HudSurfaceVariant,
                    border = BorderStroke(1.dp, if (current) HudAccent else HudOutline),
                    modifier = Modifier.alpha(if (linked) 1f else 0.5f)
                ) {
                    Text(
                        name.replace('_', ' '),
                        color = if (current) HudBackground else HudText,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
        Hint("Tap a mode to switch. The highlighted mode is active.")
    }
}

@Composable
private fun FlightActionsCard(
    state: DroneState,
    details: VehicleDetails,
    linked: Boolean,
    vm: MavlinkViewModel,
    confirm: (ImageVector, String, String, String, Color, () -> Unit) -> Unit
) {
    val armed = state.isArmed
    var takeoffAlt by remember { mutableFloatStateOf(5f) }

    DataCard(Icons.Default.Flight, "Flight actions") {
        // Arm / disarm (normal arming runs the autopilot's pre-arm safety checks)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.alpha(if (linked) 1f else 0.4f)) {
                HoldToConfirmButton(
                    onConfirmed = { if (linked) vm.arm(!armed, force = false) },
                    icon = if (armed) Icons.Default.LockOpen else Icons.Default.Lock,
                    label = if (armed) "DISARM" else "ARM",
                    description = if (armed) "Disarm" else "Arm",
                    color = if (armed) HudDanger else HudOk,
                    size = 56.dp
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                if (armed) "Hold to disarm. Only works on the ground."
                else "Hold to arm. The autopilot runs its pre-arm safety checks first; if arming is refused, the reason appears above.",
                color = HudTextMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionDivider()

        // Takeoff with altitude
        Text("Takeoff altitude: ${takeoffAlt.roundToInt()} m", color = HudText, style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = takeoffAlt,
            onValueChange = { takeoffAlt = it },
            valueRange = 1f..30f,
            steps = 28,
            colors = sliderColors()
        )
        ActionButton(
            Icons.Default.FlightTakeoff, "TAKE OFF", HudAccent,
            enabled = linked && armed,
            modifier = Modifier.fillMaxWidth()
        ) {
            val alt = takeoffAlt.roundToInt()
            confirm(
                Icons.Default.FlightTakeoff, "Take off to $alt m?",
                "The drone will switch to LOITER, climb to $alt m and hover. Make sure the area around it is clear.",
                "TAKE OFF", HudAccent
            ) { vm.takeoff(alt.toFloat()) }
        }
        if (linked && !armed) Hint("Arm the drone to enable takeoff.")

        SectionDivider()

        ActionGrid(
            buildList {
                add(GridAction(Icons.Default.FlightLand, "LAND", HudWarn, linked) {
                    confirm(Icons.Default.FlightLand, "Land now?", "The drone will descend and land where it is right now.", "LAND", HudWarn) { vm.land() }
                })
                add(GridAction(Icons.Default.Home, "RTL", HudWarn, linked) {
                    confirm(Icons.Default.Home, "Return to launch?", "The drone will fly back to its home point and land. It may climb first to reach a safe altitude.", "RETURN HOME", HudWarn) { vm.rtl() }
                })
                if (VehicleModeMapper.isCopter(details.mavType)) {
                    add(GridAction(Icons.Default.PanTool, "BRAKE", HudText, linked) { vm.setMode(17) })
                }
                add(GridAction(Icons.Default.Pause, "PAUSE", HudText, linked) { vm.pauseMission(resume = false) })
                add(GridAction(Icons.Default.PlayArrow, "RESUME", HudText, linked) { vm.pauseMission(resume = true) })
                add(GridAction(Icons.Default.Route, "START MISSION", HudText, linked) {
                    confirm(Icons.Default.Route, "Start mission?", "The drone will start flying the mission loaded on the autopilot from the first waypoint.", "START", HudAccent) { vm.startMission() }
                })
                add(GridAction(Icons.Default.AddLocation, "SET HOME HERE", HudText, linked && state.hasPosition) {
                    confirm(Icons.Default.AddLocation, "Set home here?", "The drone's current position becomes the new home point. RTL will return here.", "SET HOME", HudAccent) { vm.setHomeHere() }
                })
            }
        )

        SectionDivider()

        // Emergency stop: hold longer than normal arming so it can't happen by accident
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.alpha(if (linked) 1f else 0.4f)) {
                HoldToConfirmButton(
                    onConfirmed = { if (linked) vm.emergencyStop() },
                    icon = Icons.Default.Dangerous,
                    label = "STOP",
                    description = "Emergency motor stop",
                    color = HudDanger,
                    holdMillis = 1500,
                    size = 56.dp
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("EMERGENCY MOTOR STOP", color = HudDanger, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Hold 1.5 s. Cuts the motors instantly, even in the air. The drone WILL fall. Last resort only.",
                    color = HudTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotorTestCard(linked: Boolean, armed: Boolean, vm: MavlinkViewModel) {
    var propsRemoved by remember { mutableStateOf(false) }
    var motorCount by remember { mutableIntStateOf(4) }
    var throttle by remember { mutableFloatStateOf(10f) }
    var duration by remember { mutableFloatStateOf(2f) }
    val ready = linked && !armed && propsRemoved

    DataCard(Icons.Default.Toys, "Motor test") {
        WarningBox("REMOVE ALL PROPELLERS before testing motors. Motors will spin.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = propsRemoved,
                onCheckedChange = { propsRemoved = it },
                colors = CheckboxDefaults.colors(checkedColor = HudAccent, checkmarkColor = HudBackground, uncheckedColor = HudTextMuted)
            )
            Text("Propellers are removed", color = HudText, style = MaterialTheme.typography.bodyMedium)
        }
        if (armed) Hint("Disarm the drone to test motors.")

        Spacer(Modifier.height(4.dp))
        Text("Motors", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(4, 6, 8).forEach { n ->
                FilterChip(
                    selected = motorCount == n,
                    onClick = { motorCount = n },
                    label = { Text("$n") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = HudSurfaceVariant,
                        labelColor = HudTextMuted,
                        selectedContainerColor = HudAccent.copy(alpha = 0.2f),
                        selectedLabelColor = HudAccent
                    )
                )
            }
        }

        Text("Throttle: ${throttle.roundToInt()}%", color = HudText, style = MaterialTheme.typography.bodyMedium)
        Slider(value = throttle, onValueChange = { throttle = it }, valueRange = 5f..30f, steps = 24, colors = sliderColors())
        Text("Duration: ${duration.roundToInt()} s", color = HudText, style = MaterialTheme.typography.bodyMedium)
        Slider(value = duration, onValueChange = { duration = it }, valueRange = 1f..5f, steps = 3, colors = sliderColors())

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (i in 1..motorCount) {
                val letter = ('A' + i - 1).toString()
                Surface(
                    onClick = { vm.motorTest(i, throttle.roundToInt().toFloat(), duration.roundToInt().toFloat()) },
                    enabled = ready,
                    shape = RoundedCornerShape(12.dp),
                    color = HudSurfaceVariant,
                    border = BorderStroke(1.dp, HudOutline),
                    modifier = Modifier
                        .size(width = 64.dp, height = 52.dp)
                        .alpha(if (ready) 1f else 0.4f)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(letter, color = HudText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Motor $i", color = HudTextMuted, fontSize = 10.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(Icons.Default.PlayArrow, "TEST ALL", HudAccent, ready, Modifier.weight(1f)) {
                vm.motorTest(1, throttle.roundToInt().toFloat(), duration.roundToInt().toFloat(), count = motorCount)
            }
            ActionButton(Icons.Default.Stop, "STOP", HudDanger, linked, Modifier.weight(1f)) { vm.stopMotorTest() }
        }
        Hint("Motor A is front-right; letters continue clockwise (ArduPilot test order). Check each motor spins in the right direction.")
    }
}

@Composable
private fun CalibrationCard(linked: Boolean, armed: Boolean, cal: CalibrationState, vm: MavlinkViewModel) {
    val ready = linked && !armed
    var accelStarted by remember { mutableStateOf(false) }

    DataCard(Icons.Default.Tune, "Calibration") {
        if (armed) WarningBox("Disarm the drone to calibrate sensors.")

        CalRow(Icons.Default.Sync, "Gyroscope", "Keep the drone completely still.", "START", ready) { vm.calibrateGyro() }
        CalRow(Icons.Default.Straighten, "Level horizon", "Place the drone on a flat, level surface.", "START", ready) { vm.calibrateLevel() }
        CalRow(Icons.Default.Speed, "Accelerometer (simple)", "Place the drone level and keep it still.", "START", ready) { vm.calibrateAccelSimple() }
        CalRow(Icons.Default.Compress, "Barometer", "Keep the drone still. Resets the altitude zero point.", "START", ready) { vm.calibrateBaro() }

        SectionDivider()

        // 6-position accelerometer wizard, driven by the positions the autopilot asks for
        Text("Accelerometer (6 positions)", color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        val pos = cal.accelPosition
        when {
            pos == ACCEL_CAL_SUCCESS -> {
                ResultLine("Accelerometer calibrated. Reboot the autopilot to apply.", HudOk)
                TextButton(onClick = { vm.resetAccelCalibration(); accelStarted = false }) { Text("Done", color = HudAccent) }
            }
            pos == ACCEL_CAL_FAILED -> {
                ResultLine("Accelerometer calibration failed. Try again, holding each position still.", HudDanger)
                TextButton(onClick = { vm.resetAccelCalibration(); accelStarted = false }) { Text("OK", color = HudAccent) }
            }
            pos != null && pos in 1..6 -> {
                Text("Step $pos of 6", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                Text(ACCEL_CAL_POSITIONS[pos].orEmpty(), color = HudAccent, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(
                    progress = { (pos - 1) / 6f },
                    color = HudAccent,
                    trackColor = HudSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(Icons.Default.Check, "DONE, NEXT", HudAccent, linked, Modifier.weight(1f)) { vm.confirmAccelPosition(pos) }
                    TextButton(onClick = { vm.resetAccelCalibration(); accelStarted = false }) { Text("Cancel", color = HudText) }
                }
                Hint("Hold the drone still in this position, then tap DONE.")
            }
            accelStarted -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = HudAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Waiting for the autopilot…", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { accelStarted = false }) { Text("Cancel", color = HudText) }
            }
            else -> {
                Text("Guides you through placing the drone in 6 orientations.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                ActionButton(Icons.Default.PlayArrow, "START", HudAccent, ready, Modifier.padding(top = 6.dp)) {
                    accelStarted = true
                    vm.startAccelCalibration()
                }
            }
        }

        SectionDivider()

        // Compass (onboard calibration with live progress)
        Text("Compass", color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        if (cal.compass.isEmpty()) {
            Text("Rotate the drone slowly around all axes until every bar reaches 100%.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
            ActionButton(Icons.Default.PlayArrow, "START", HudAccent, ready, Modifier.padding(top = 6.dp)) { vm.startCompassCalibration() }
        } else {
            Text("Keep rotating: nose down, each side, upside down, and around.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
            cal.compass.toSortedMap().forEach { (id, c) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text("Compass ${id + 1}", color = HudText, fontSize = 12.sp, modifier = Modifier.width(80.dp))
                    LinearProgressIndicator(
                        progress = { c.percent / 100f },
                        color = when {
                            !c.finished -> HudAccent
                            c.succeeded -> HudOk
                            else -> HudDanger
                        },
                        trackColor = HudSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        magCalStatusLabel(c.status, c.percent),
                        color = if (c.finished && !c.succeeded) HudDanger else HudTextMuted,
                        fontSize = 11.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(96.dp)
                    )
                }
                c.fitness?.let { Text("Fitness %.1f (lower is better)".format(it), color = HudTextMuted, fontSize = 11.sp, modifier = Modifier.padding(start = 80.dp)) }
            }
            val allDone = cal.compass.values.all { it.finished }
            if (allDone) {
                val ok = cal.compass.values.all { it.succeeded }
                ResultLine(
                    if (ok) "Compass calibrated and saved. Reboot the autopilot to apply." else "Compass calibration failed. Move away from metal and try again.",
                    if (ok) HudOk else HudDanger
                )
                TextButton(onClick = { vm.cancelCompassCalibration() }) { Text("Done", color = HudAccent) }
            } else {
                ActionButton(Icons.Default.Stop, "CANCEL", HudDanger, linked, Modifier.padding(top = 6.dp)) { vm.cancelCompassCalibration() }
            }
        }
    }
}

@Composable
private fun SystemCard(linked: Boolean, armed: Boolean, onReboot: () -> Unit) {
    DataCard(Icons.Default.Memory, "System") {
        CalRow(Icons.Default.RestartAlt, "Reboot autopilot", "Needed after compass and accelerometer calibration.", "REBOOT", linked && !armed, onReboot)
        if (armed) Hint("Disarm the drone to reboot the autopilot.")
    }
}

// --- Building blocks -------------------------------------------------------------

@Composable
private fun ActionButton(
    icon: ImageVector,
    label: String,
    color: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        modifier = modifier.alpha(if (enabled) 1f else 0.4f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        }
    }
}

private class GridAction(
    val icon: ImageVector,
    val label: String,
    val color: Color,
    val enabled: Boolean,
    val onClick: () -> Unit
)

/** Action buttons laid out two per row. */
@Composable
private fun ActionGrid(actions: List<GridAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { a -> ActionButton(a.icon, a.label, a.color, a.enabled, Modifier.weight(1f), a.onClick) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CalRow(icon: ImageVector, title: String, description: String, buttonLabel: String, enabled: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Icon(icon, contentDescription = null, tint = HudAccent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            Text(description, color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        ActionButton(Icons.Default.PlayArrow, buttonLabel, HudAccent, enabled, onClick = onClick)
    }
}

@Composable
private fun WarningBox(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(HudDanger.copy(alpha = 0.15f))
            .border(1.dp, HudDanger.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = HudDanger, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ResultLine(text: String, color: Color) {
    Text(text, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, color = HudTextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(color = HudOutline, modifier = Modifier.padding(vertical = 12.dp))
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = HudAccent,
    activeTrackColor = HudAccent,
    inactiveTrackColor = HudSurfaceVariant,
    activeTickColor = HudBackground.copy(alpha = 0.4f),
    inactiveTickColor = HudOutline
)

private fun magCalStatusLabel(status: Int, percent: Int): String = when (status) {
    0 -> "Not started"
    1 -> "Waiting"
    2, 3 -> "$percent%"
    4 -> "Success"
    5 -> "Failed"
    6 -> "Bad orientation"
    7 -> "Bad radius"
    else -> "$percent%"
}

private fun commandLabel(id: Int): String = when (id) {
    176 -> "Flight mode"
    400 -> "Arm/disarm"
    22 -> "Takeoff"
    21 -> "Land"
    20 -> "Return to launch"
    209 -> "Motor test"
    241 -> "Calibration"
    42424 -> "Compass calibration"
    42426 -> "Cancel compass calibration"
    42429 -> "Accelerometer position"
    246 -> "Reboot"
    179 -> "Set home"
    300 -> "Mission start"
    193 -> "Pause/resume"
    else -> "Command $id"
}
