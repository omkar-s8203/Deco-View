package com.decouvertes.decoviews.ui.mission

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.model.MissionCommand
import com.decouvertes.decoviews.model.MissionItem
import com.decouvertes.decoviews.model.MissionMath
import com.decouvertes.decoviews.model.MissionTransfer
import com.decouvertes.decoviews.model.VehicleDetails
import com.decouvertes.decoviews.telemetry.VehicleModeMapper
import com.decouvertes.decoviews.ui.components.HudConfirmDialog
import com.decouvertes.decoviews.ui.theme.*
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Mission tab: Mission Planner-style planning on an OpenStreetMap map. Tap the map to add
 * waypoints (in ADD mode), long-press and drag a waypoint to move it, edit items in the
 * list, then write the mission to the drone. Missions can be saved/loaded as
 * Mission Planner .waypoints files.
 */
@Composable
fun MissionPlannerContent(
    droneState: DroneState,
    details: VehicleDetails,
    vm: MissionViewModel = hiltViewModel()
) {
    val items by vm.items.collectAsState()
    val selectedKey by vm.selectedKey.collectAsState()
    val defaultAlt by vm.defaultAltitude.collectAsState()
    val cruiseSpeed by vm.cruiseSpeed.collectAsState()
    val plannedHome by vm.plannedHome.collectAsState()
    val transfer by vm.transfer.collectAsState()
    val notice by vm.notice.collectAsState()
    val terrain by vm.terrain.collectAsState()
    val safetyMargin by vm.safetyMargin.collectAsState()
    var showTerrain by rememberSaveable { mutableStateOf(false) }
    var terrainExpanded by rememberSaveable { mutableStateOf(false) }
    var terrainCursor by remember { mutableStateOf<Int?>(null) }
    var confirmTerrainWrite by remember { mutableStateOf(false) }
    var showAutoFix by remember { mutableStateOf(false) }
    val autoFixing by vm.autoFixing.collectAsState()
    val autoFixResult by vm.autoFixResult.collectAsState()
    val profile = (terrain as? TerrainState.Ready)?.profile
    LaunchedEffect(profile) { terrainCursor = null }
    val dangerRuns = remember(profile) { profile?.dangerRuns() ?: emptyList() }
    val cursorPosition = terrainCursor?.let { profile?.samples?.getOrNull(it) }?.let { it.lat to it.lon }

    var addMode by rememberSaveable { mutableStateOf(true) }
    // Rally mode: map taps place rally points instead of waypoints
    var rallyMode by rememberSaveable { mutableStateOf(false) }
    val rallyPoints by vm.rallyPoints.collectAsState()
    val selectedRally by vm.selectedRally.collectAsState()
    var layer by rememberSaveable { mutableStateOf(MapLayer.STREET) }
    var confirmStart by remember { mutableStateOf(false) }
    var confirmClearDrone by remember { mutableStateOf(false) }
    val camera = remember { MissionMapCamera() }

    val linked = droneState.isConnected
    val home = when {
        linked && droneState.hasHome -> MapPosition(droneState.homeLatitude, droneState.homeLongitude)
        plannedHome != null -> MapPosition(plannedHome!!.first, plannedHome!!.second)
        else -> null
    }
    val vehicle = if (linked && droneState.hasPosition) MapPosition(droneState.latitude, droneState.longitude, droneState.heading.toFloat()) else null
    // MISSION_CURRENT counts home as item 0
    val activeIndex = if (linked) details.missionSeq?.minus(1)?.takeIf { it >= 0 } else null
    val stats = remember(items, home) { MissionMath.stats(items, home?.lat, home?.lon) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri?.let { vm.saveToFile(it) }
    }
    val loadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.loadFromFile(it) }
    }

    // Map on top, terrain graph below it (never covering the map or its buttons)
    val map: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier) {
            val graphHeight = if (maxHeight < 520.dp) 120.dp else 170.dp
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    Modifier
                        .fillMaxWidth()
                        .weight(if (showTerrain && terrainExpanded) 0.3f else 1f)
                ) {
                    // Short map: buttons become one compact row
                    val compactControls = maxHeight < 400.dp
                    MissionMap(
                        items = items,
                        selectedKey = selectedKey,
                        activeIndex = activeIndex,
                        home = home,
                        vehicle = vehicle,
                        layer = layer,
                        camera = camera,
                        dangerRuns = dangerRuns,
                        cursor = if (showTerrain) cursorPosition else null,
                        onMapTap = { lat, lon ->
                            when {
                                addMode && rallyMode -> vm.addRally(lat, lon)
                                addMode -> vm.addWaypoint(lat, lon)
                                else -> { vm.select(null); vm.selectRally(null) }
                            }
                        },
                        onItemTap = { vm.select(it) },
                        onItemDragged = { key, lat, lon -> vm.move(key, lat, lon) },
                        rallyPoints = rallyPoints,
                        selectedRallyKey = selectedRally,
                        onRallyTap = { vm.selectRally(it) },
                        onRallyDragged = { key, lat, lon -> vm.moveRally(key, lat, lon) },
                        modifier = Modifier.fillMaxSize()
                    )
                    MapControls(
                        addMode = addMode,
                        onToggleAdd = { addMode = !addMode },
                        layer = layer,
                        onToggleLayer = { layer = if (layer == MapLayer.STREET) MapLayer.TOPO else MapLayer.STREET },
                        onCenterDrone = vehicle?.let { v -> { camera.centerOn(v.lat, v.lon) } },
                        rallyOn = rallyMode,
                        onToggleRally = {
                            rallyMode = !rallyMode
                            if (rallyMode) addMode = true
                        },
                        terrainOn = showTerrain,
                        terrainAlert = profile != null && profile.dangerCount > 0,
                        onToggleTerrain = { showTerrain = !showTerrain },
                        onFitMission = {
                            val pts = items.filter { it.isOnMap }.map { it.latitude to it.longitude } + listOfNotNull(home?.let { it.lat to it.lon })
                            camera.fit(pts)
                        },
                        horizontal = compactControls,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    )
                    if (!showTerrain) {
                        StatsBar(stats.distanceM, stats.durationS(cruiseSpeed), stats.waypoints, stats.maxAltitudeM, Modifier.align(Alignment.BottomStart).padding(10.dp))
                    }
                    // Hint only until the first waypoint (or rally point) is placed
                    if (addMode && (if (rallyMode) rallyPoints.isEmpty() else items.none { it.isOnMap })) {
                        Text(
                            if (rallyMode) "Tap the map to add a rally point" else "Tap the map to add a waypoint",
                            color = HudBackground,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                // Compact: just below the button row (the stats box is at the bottom)
                                .align(Alignment.TopCenter)
                                .padding(start = 10.dp, end = 10.dp, top = if (compactControls) 68.dp else 10.dp)
                                .clip(RoundedCornerShape(50))
                                .background(HudAccent)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                if (showTerrain) {
                    TerrainPanel(
                        state = terrain,
                        safetyMargin = safetyMargin,
                        onSafetyMarginChange = { vm.setSafetyMargin(it) },
                        cursorIndex = terrainCursor,
                        onCursorChange = { terrainCursor = it },
                        expanded = terrainExpanded,
                        onToggleExpanded = { terrainExpanded = !terrainExpanded },
                        onRetry = { vm.retryTerrain() },
                        onClose = { showTerrain = false },
                        graphHeight = graphHeight,
                        autoFixing = autoFixing,
                        autoFixResult = autoFixResult,
                        onAutoFix = { showAutoFix = true },
                        onUndoAutoFix = { vm.undoAutoFix() },
                        onDismissAutoFix = { vm.dismissAutoFixResult() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (terrainExpanded) Modifier.weight(0.7f) else Modifier)
                    )
                }
            }
        }
    }

    val panel: @Composable (Modifier) -> Unit = { modifier ->
        MissionPanel(
            items = items,
            selectedKey = selectedKey,
            activeIndex = activeIndex,
            defaultAlt = defaultAlt,
            cruiseSpeed = cruiseSpeed,
            transfer = transfer,
            notice = notice,
            linked = linked,
            isCopter = VehicleModeMapper.isCopter(details.mavType),
            vm = vm,
            terrainWarning = profile?.let { p ->
                when {
                    p.collides -> "The flight path goes through the terrain (lowest ${p.lowest?.clearance?.roundToInt()} m)."
                    p.dangerCount > 0 -> "The flight path comes within ${p.lowest?.clearance?.roundToInt()} m of the ground (margin ${safetyMargin.roundToInt()} m)."
                    else -> null
                }
            },
            terrainCollides = profile?.collides == true,
            onShowTerrain = { showTerrain = true },
            rallyPoints = rallyPoints,
            selectedRally = selectedRally,
            rallyMode = rallyMode,
            onToggleRallyMode = {
                rallyMode = !rallyMode
                if (rallyMode) addMode = true
            },
            droneHasPosition = droneState.isConnected && droneState.hasPosition,
            onAutoFix = {
                showTerrain = true
                showAutoFix = true
            },
            onWrite = { if (profile?.collides == true) confirmTerrainWrite = true else vm.writeToVehicle() },
            onSaveFile = { saveLauncher.launch("mission.waypoints") },
            onLoadFile = { loadLauncher.launch(arrayOf("*/*")) },
            onStart = { confirmStart = true },
            onClearDrone = { confirmClearDrone = true },
            modifier = modifier
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 720.dp) {
            Row(Modifier.fillMaxSize()) {
                map(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.width(360.dp).fillMaxHeight())
            }
        } else {
            // Portrait: map + graph get more room while the terrain graph is open
            Column(Modifier.fillMaxSize()) {
                map(Modifier.fillMaxWidth().weight(if (showTerrain) 0.7f else 0.5f))
                panel(Modifier.fillMaxWidth().weight(if (showTerrain) 0.3f else 0.5f))
            }
        }
    }

    if (confirmStart) {
        HudConfirmDialog(
            icon = Icons.Default.PlayArrow,
            title = "Start mission?",
            message = "The drone switches to AUTO and flies the mission stored on it. Write your latest changes first. A copter must be armed, and the mission should begin with Takeoff.",
            confirmLabel = "START",
            confirmColor = HudAccent,
            onConfirm = { confirmStart = false; vm.startMission() },
            onDismiss = { confirmStart = false }
        )
    }
    if (showAutoFix) {
        AutoFixDialog(
            safetyMargin = safetyMargin,
            defaultTarget = max(safetyMargin + 15f, defaultAlt),
            onApply = { mode, target ->
                showAutoFix = false
                vm.autoFix(mode, target)
            },
            onDismiss = { showAutoFix = false }
        )
    }
    if (confirmTerrainWrite) {
        HudConfirmDialog(
            icon = Icons.Default.Terrain,
            title = "Mission hits terrain",
            message = "The planned flight path goes below the ground (${profile?.lowest?.clearance?.roundToInt()} m clearance). Raise the altitude of the red section before flying. Write anyway?",
            confirmLabel = "WRITE ANYWAY",
            confirmColor = HudDanger,
            onConfirm = { confirmTerrainWrite = false; vm.writeToVehicle() },
            onDismiss = { confirmTerrainWrite = false }
        )
    }
    if (confirmClearDrone) {
        HudConfirmDialog(
            icon = Icons.Default.DeleteForever,
            title = "Clear mission on drone?",
            message = "Deletes the mission stored on the flight controller. Your plan in the app is kept.",
            confirmLabel = "CLEAR",
            confirmColor = HudDanger,
            onConfirm = { confirmClearDrone = false; vm.clearOnVehicle() },
            onDismiss = { confirmClearDrone = false }
        )
    }
}

// --- Map overlays ------------------------------------------------------------------

@Composable
private fun MapControls(
    addMode: Boolean,
    onToggleAdd: () -> Unit,
    layer: MapLayer,
    onToggleLayer: () -> Unit,
    onCenterDrone: (() -> Unit)?,
    onFitMission: () -> Unit,
    rallyOn: Boolean,
    onToggleRally: () -> Unit,
    terrainOn: Boolean,
    terrainAlert: Boolean,
    onToggleTerrain: () -> Unit,
    horizontal: Boolean = false,
    modifier: Modifier = Modifier
) {
    val content: @Composable () -> Unit = {
        MapButton(if (addMode) Icons.Default.AddLocationAlt else Icons.Default.PanTool, if (addMode) "ADD" else "MOVE", addMode, onToggleAdd)
        MapButton(Icons.Default.Flag, "RALLY", rallyOn, onToggleRally)
        MapButton(Icons.Default.Layers, layer.label.uppercase(), false, onToggleLayer)
        MapButton(Icons.Default.ZoomOutMap, "FIT", false, onFitMission)
        if (onCenterDrone != null) MapButton(Icons.Default.MyLocation, "DRONE", false, onCenterDrone)
        Box {
            MapButton(Icons.Default.Terrain, "TERRAIN", terrainOn, onToggleTerrain)
            if (terrainAlert) {
                // Red dot: part of the route is too close to the ground
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(HudDanger)
                )
            }
        }
    }
    if (horizontal) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun MapButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (active) HudAccent else HudGlassStrong,
        border = BorderStroke(1.dp, if (active) HudAccent else HudGlassBorder),
        modifier = Modifier.size(width = 56.dp, height = 50.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = label, tint = if (active) HudBackground else HudText, modifier = Modifier.size(20.dp))
            Text(label, color = if (active) HudBackground else HudText, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun StatsBar(distanceM: Double, durationS: Int, waypoints: Int, maxAlt: Float, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(HudGlassStrong)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Stat("DIST", if (distanceM < 1000) "${distanceM.roundToInt()} m" else "%.2f km".format(distanceM / 1000))
        Stat("TIME", "%d:%02d".format(durationS / 60, durationS % 60))
        Stat("WPS", "$waypoints")
        Stat("MAX ALT", "${maxAlt.roundToInt()} m")
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, color = HudTextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Text(value, color = HudText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

// --- Side panel --------------------------------------------------------------------

@Composable
private fun MissionPanel(
    items: List<MissionItem>,
    selectedKey: Long?,
    activeIndex: Int?,
    defaultAlt: Float,
    cruiseSpeed: Float,
    transfer: MissionTransfer,
    notice: String?,
    linked: Boolean,
    isCopter: Boolean,
    vm: MissionViewModel,
    terrainWarning: String?,
    terrainCollides: Boolean,
    onShowTerrain: () -> Unit,
    rallyPoints: List<com.decouvertes.decoviews.model.RallyPoint>,
    selectedRally: Long?,
    rallyMode: Boolean,
    onToggleRallyMode: () -> Unit,
    droneHasPosition: Boolean,
    onAutoFix: () -> Unit,
    onWrite: () -> Unit,
    onSaveFile: () -> Unit,
    onLoadFile: () -> Unit,
    onStart: () -> Unit,
    onClearDrone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val busy = transfer is MissionTransfer.InProgress
    val listState = rememberLazyListState()
    var menuOpen by remember { mutableStateOf(false) }

    // Keep the selected item visible
    LaunchedEffect(selectedKey) {
        val index = items.indexOfFirst { it.key == selectedKey }
        if (index >= 0) listState.animateScrollToItem(index + HEADER_ITEMS)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.background(HudBackground),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Drone transfer
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PanelButton(Icons.Default.Download, "READ", linked && !busy, Modifier.weight(1f)) { vm.readFromVehicle() }
                    PanelButton(Icons.Default.Upload, "WRITE", linked && !busy && items.isNotEmpty(), Modifier.weight(1f), highlight = true) { onWrite() }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "More mission options", tint = HudText) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            MenuItem(Icons.Default.Save, "Save to file (.waypoints)", items.isNotEmpty()) { menuOpen = false; onSaveFile() }
                            MenuItem(Icons.Default.FolderOpen, "Load from file", true) { menuOpen = false; onLoadFile() }
                            MenuItem(Icons.Default.PlaylistRemove, "Clear plan in app", items.isNotEmpty()) { menuOpen = false; vm.clearPlan() }
                            MenuItem(Icons.Default.DeleteForever, "Clear mission on drone", linked && !busy) { menuOpen = false; onClearDrone() }
                        }
                    }
                }
                PanelButton(Icons.Default.PlayArrow, "START MISSION", linked && !busy, Modifier.fillMaxWidth()) { onStart() }
                TransferStatus(transfer, onDismiss = { vm.dismissTransferStatus() })
                notice?.let {
                    LaunchedEffect(it) {
                        kotlinx.coroutines.delay(3000)
                        vm.consumeNotice()
                    }
                    Text(it, color = HudAccent, style = MaterialTheme.typography.bodySmall)
                }
                if (!linked) Text("Connect to the drone to read or write missions. You can still plan and save to a file.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        // 2. Defaults
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("New item altitude: ${defaultAlt.roundToInt()} m", color = HudText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.applyAltitudeToAll() }, enabled = items.isNotEmpty()) { Text("Apply to all", color = HudAccent, fontSize = 12.sp) }
                }
                Slider(value = defaultAlt, onValueChange = { vm.setDefaultAltitude(it.roundToInt().toFloat()) }, valueRange = 2f..120f, colors = sliderColors())
                Text("Cruise speed for estimate: ${cruiseSpeed.roundToInt()} m/s", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
                Slider(value = cruiseSpeed, onValueChange = { vm.setCruiseSpeed(it.roundToInt().toFloat()) }, valueRange = 1f..25f, colors = sliderColors())
            }
        }

        // 3. Quick add
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(MissionCommand.TAKEOFF, MissionCommand.RETURN_TO_LAUNCH, MissionCommand.CHANGE_SPEED, MissionCommand.DELAY).forEach { cmd ->
                    AssistChip(
                        onClick = { vm.addCommand(cmd) },
                        label = { Text("+ ${cmd.label}", fontSize = 12.sp) },
                        colors = AssistChipDefaults.assistChipColors(containerColor = HudSurfaceVariant, labelColor = HudText),
                        border = BorderStroke(1.dp, HudOutline)
                    )
                }
            }
        }

        // 4. Warnings
        item {
            terrainWarning?.let { warning ->
                val color = if (terrainCollides) HudDanger else HudWarn
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(color.copy(alpha = 0.15f))
                        .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Terrain, null, tint = color, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(warning, color = HudText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onShowTerrain) { Text("View", color = color) }
                    TextButton(onClick = onAutoFix) { Text("Auto-fix", color = color, fontWeight = FontWeight.Bold) }
                }
            }
            if (isCopter && items.isNotEmpty() && items.first().commandId != MissionCommand.TAKEOFF.id) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(HudWarn.copy(alpha = 0.15f))
                        .border(1.dp, HudWarn.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, null, tint = HudWarn, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("A copter mission should start with Takeoff.", color = HudText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.addCommand(MissionCommand.TAKEOFF) }) { Text("Add", color = HudWarn) }
                }
            } else if (items.isEmpty()) {
                Text("No mission yet. Turn on ADD and tap the map, READ the drone's mission, or load a .waypoints file.", color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        // 5. Rally points
        item {
            RallySection(
                points = rallyPoints,
                selectedKey = selectedRally,
                rallyMode = rallyMode,
                onToggleRallyMode = onToggleRallyMode,
                linked = linked,
                busy = busy,
                droneHasPosition = droneHasPosition,
                vm = vm
            )
        }

        // 6. Items
        itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
            MissionRow(
                index = index,
                item = item,
                previous = items.getOrNull(index - 1),
                selected = item.key == selectedKey,
                active = index == activeIndex,
                isFirst = index == 0,
                isLast = index == items.lastIndex,
                vm = vm
            )
        }
    }
}

/** Number of LazyColumn entries before the mission items. */
private const val HEADER_ITEMS = 5

@Composable
private fun TransferStatus(transfer: MissionTransfer, onDismiss: () -> Unit) {
    when (transfer) {
        MissionTransfer.Idle -> Unit
        is MissionTransfer.InProgress -> Column {
            Text(
                if (transfer.total > 0) "${transfer.label}… ${transfer.done}/${transfer.total}" else "${transfer.label}…",
                color = HudText, style = MaterialTheme.typography.bodySmall
            )
            if (transfer.total > 0) {
                LinearProgressIndicator(
                    progress = { transfer.done / transfer.total.toFloat() },
                    color = HudAccent, trackColor = HudSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
            } else {
                LinearProgressIndicator(color = HudAccent, trackColor = HudSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        is MissionTransfer.Finished -> StatusLine(Icons.Default.CheckCircle, transfer.message, HudOk, onDismiss)
        is MissionTransfer.Failed -> StatusLine(Icons.Default.Error, transfer.message, HudDanger, onDismiss)
    }
}

@Composable
private fun StatusLine(icon: ImageVector, text: String, color: Color, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = color, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Close, "Dismiss", tint = HudTextMuted, modifier = Modifier.size(16.dp)) }
    }
}

@Composable
private fun MissionRow(
    index: Int,
    item: MissionItem,
    previous: MissionItem?,
    selected: Boolean,
    active: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    vm: MissionViewModel
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) HudSurfaceVariant else HudSurface)
            .border(1.dp, if (selected) HudAccent else if (active) HudOk else HudOutline, shape)
            .clickable { vm.select(if (selected) null else item.key) }
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (active) HudOk else if (selected) HudAccent else HudBackground)
                    .border(1.5.dp, if (active || selected) Color.Transparent else HudAccent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("${index + 1}", color = if (active || selected) HudBackground else HudText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.label, color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                Text(rowSummary(item, previous), color = HudTextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
            if (active) Text("ACTIVE", color = HudOk, fontWeight = FontWeight.Bold, fontSize = 10.sp)
        }

        if (selected) {
            Spacer(Modifier.height(10.dp))
            ItemEditor(item, isFirst, isLast, vm)
        }
    }
}

@Composable
private fun ItemEditor(item: MissionItem, isFirst: Boolean, isLast: Boolean, vm: MissionViewModel) {
    var typeMenu by remember { mutableStateOf(false) }
    val command = item.command

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Command type
        Box {
            OutlinedButton(
                onClick = { typeMenu = true },
                border = BorderStroke(1.dp, HudOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(item.label, color = HudText, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, null, tint = HudText)
            }
            DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                MissionCommand.entries.forEach { cmd ->
                    DropdownMenuItem(
                        text = { Text(cmd.label, color = HudText) },
                        onClick = { typeMenu = false; vm.setCommand(item.key, cmd) }
                    )
                }
            }
        }

        // Altitude (relative to home)
        if (command == null || command.hasPosition || command == MissionCommand.TAKEOFF) {
            Stepper("Altitude", "${item.altitude.roundToInt()} m", onMinus = {
                vm.updateItem(item.key) { it.copy(altitude = (it.altitude - 1).coerceAtLeast(0f)) }
            }, onPlus = {
                vm.updateItem(item.key) { it.copy(altitude = it.altitude + 1) }
            })
            // Range grows for high (e.g. terrain-fixed) altitudes so the slider isn't pinned
            val sliderMax = max(150f, ceil(item.altitude / 50f) * 50f)
            Slider(
                value = item.altitude.coerceIn(0f, sliderMax),
                onValueChange = { v -> vm.updateItem(item.key) { it.copy(altitude = v.roundToInt().toFloat()) } },
                valueRange = 0f..sliderMax,
                colors = sliderColors()
            )
        }

        command?.param1Label?.let { label ->
            val step = if (command == MissionCommand.LOITER_TURNS) 1f else 5f
            Stepper(label, formatParam(item.param1), onMinus = {
                vm.updateItem(item.key) { it.copy(param1 = (it.param1 - step).coerceAtLeast(0f)) }
            }, onPlus = {
                vm.updateItem(item.key) { it.copy(param1 = it.param1 + step) }
            })
        }
        command?.param2Label?.let { label ->
            Stepper(label, formatParam(item.param2), onMinus = {
                vm.updateItem(item.key) { it.copy(param2 = (it.param2 - 1f).coerceAtLeast(0f)) }
            }, onPlus = {
                vm.updateItem(item.key) { it.copy(param2 = it.param2 + 1f) }
            })
        }

        if (item.isOnMap) {
            Text(
                "%.7f, %.7f".format(Locale.US, item.latitude, item.longitude),
                color = HudTextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp
            )
            Text("Long-press the marker on the map and drag to move it.", color = HudTextMuted, fontSize = 11.sp)
        } else if (command?.hasPosition == true) {
            Text("No position yet. This item needs a map location.", color = HudWarn, fontSize = 11.sp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelButton(Icons.Default.ArrowUpward, "UP", !isFirst, Modifier.weight(1f)) { vm.moveUp(item.key) }
            PanelButton(Icons.Default.ArrowDownward, "DOWN", !isLast, Modifier.weight(1f)) { vm.moveDown(item.key) }
            PanelButton(Icons.Default.Delete, "DELETE", true, Modifier.weight(1f), color = HudDanger) { vm.delete(item.key) }
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = HudTextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onMinus, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Remove, "Decrease $label", tint = HudText) }
        Text(value, color = HudText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 56.dp))
        IconButton(onClick = onPlus, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Add, "Increase $label", tint = HudText) }
    }
}

@Composable
private fun PanelButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    color: Color = if (highlight) HudAccent else HudText,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (highlight) HudAccent.copy(alpha = 0.18f) else HudSurfaceVariant,
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        modifier = modifier.alpha(if (enabled) 1f else 0.4f)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = if (enabled) HudText else HudTextMuted) },
        leadingIcon = { Icon(icon, null, tint = if (enabled) HudAccent else HudTextMuted) },
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = HudAccent,
    activeTrackColor = HudAccent,
    inactiveTrackColor = HudSurfaceVariant
)

private fun rowSummary(item: MissionItem, previous: MissionItem?): String {
    val parts = mutableListOf<String>()
    val command = item.command
    if (command == null || command.hasPosition || command == MissionCommand.TAKEOFF) parts += "${item.altitude.roundToInt()} m"
    command?.param1Label?.let { if (item.param1 != 0f) parts += "${it.substringBefore(' ')} ${formatParam(item.param1)}" }
    command?.param2Label?.let { parts += "${formatParam(item.param2)} m/s" }
    if (item.isOnMap && previous != null && previous.isOnMap) {
        val d = MissionMath.distance(previous.latitude, previous.longitude, item.latitude, item.longitude)
        parts += if (d < 1000) "+${d.roundToInt()} m" else "+%.2f km".format(d / 1000)
    }
    return parts.joinToString("  ·  ")
}

private fun formatParam(v: Float): String = if (v == v.roundToInt().toFloat()) "${v.roundToInt()}" else "%.1f".format(v)

/** Lets the pilot pick how the mission is lifted clear of the terrain. */
@Composable
private fun AutoFixDialog(
    safetyMargin: Float,
    defaultTarget: Float,
    onApply: (AutoFixMode, Float) -> Unit,
    onDismiss: () -> Unit
) {
    var mode by rememberSaveable { mutableStateOf(AutoFixMode.RAISE) }
    var target by rememberSaveable { mutableFloatStateOf(defaultTarget.coerceIn(safetyMargin, 120f)) }
    val margin = safetyMargin.roundToInt()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudSurface,
        icon = { Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = HudAccent) },
        title = { Text("Fix terrain clearance", color = HudText, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FixOption(
                    selected = mode == AutoFixMode.RAISE,
                    title = "Raise waypoints",
                    description = "Keeps your waypoints and raises only the ones that need it, just enough to stay at least $margin m above the ground everywhere.",
                    onClick = { mode = AutoFixMode.RAISE }
                )
                FixOption(
                    selected = mode == AutoFixMode.FOLLOW,
                    title = "Follow terrain",
                    description = "Adds waypoints along each leg so the drone stays about ${target.roundToInt()} m above the ground: it climbs over hills and drops back down in valleys. Best for long routes and height limits.",
                    onClick = { mode = AutoFixMode.FOLLOW }
                )
                if (mode == AutoFixMode.FOLLOW) {
                    Text("Height above ground: ${target.roundToInt()} m", color = HudText, style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = target,
                        onValueChange = { target = it.roundToInt().toFloat() },
                        valueRange = safetyMargin.coerceAtMost(119f)..120f,
                        colors = sliderColors()
                    )
                }
                Text(
                    "Trees, buildings and power lines are not in the terrain data, so keep the margin generous. You can undo the change.",
                    color = HudTextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(mode, target) },
                colors = ButtonDefaults.buttonColors(containerColor = HudAccent, contentColor = HudBackground)
            ) { Text("FIX MISSION", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = HudText) } }
    )
}

@Composable
private fun FixOption(selected: Boolean, title: String, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, if (selected) HudAccent else HudOutline, shape)
            .background(if (selected) HudAccent.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = HudAccent, unselectedColor = HudTextMuted),
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            Text(description, color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
