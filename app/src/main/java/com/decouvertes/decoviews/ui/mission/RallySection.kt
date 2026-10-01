package com.decouvertes.decoviews.ui.mission

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decouvertes.decoviews.model.RallyPoint
import com.decouvertes.decoviews.ui.components.HudConfirmDialog
import com.decouvertes.decoviews.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

/** Rally point colour, matching the map markers. */
val RallyUiColor = Color(0xFFB39DFF)

/**
 * Rally points in the mission panel: what they do, drone transfer, and the list.
 * While [rallyMode] is on, taps on the map add rally points instead of waypoints.
 */
@Composable
fun RallySection(
    points: List<RallyPoint>,
    selectedKey: Long?,
    rallyMode: Boolean,
    onToggleRallyMode: () -> Unit,
    linked: Boolean,
    busy: Boolean,
    droneHasPosition: Boolean,
    vm: MissionViewModel
) {
    var confirmClear by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(HudSurface)
            .border(1.dp, if (rallyMode) RallyUiColor else HudOutline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Flag, null, tint = RallyUiColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "RALLY POINTS${if (points.isNotEmpty()) " (${points.size})" else ""}",
                color = HudText, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = rallyMode,
                onClick = onToggleRallyMode,
                label = { Text(if (rallyMode) "EDITING" else "EDIT ON MAP", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = HudSurfaceVariant,
                    labelColor = HudTextMuted,
                    selectedContainerColor = RallyUiColor,
                    selectedLabelColor = HudBackground
                )
            )
        }

        Text(
            "Safe spots for RTL. On RTL or a failsafe the drone flies to the closest rally point " +
                "(or home, if that is closer) and lands there. Smart RTL retraces its path and doesn't use them.",
            color = HudTextMuted, style = MaterialTheme.typography.bodySmall
        )
        if (rallyMode) {
            Text("Tap the map to place a rally point; long-press and drag to move one.", color = RallyUiColor, style = MaterialTheme.typography.bodySmall)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction(Icons.Default.Download, "READ", linked && !busy, Modifier.weight(1f)) { vm.readRallyFromVehicle() }
            SmallAction(Icons.Default.Upload, "WRITE", linked && !busy && points.isNotEmpty(), Modifier.weight(1f), RallyUiColor) { vm.writeRallyToVehicle() }
            SmallAction(Icons.Default.DeleteForever, "CLEAR", linked && !busy, Modifier.weight(1f), HudDanger) { confirmClear = true }
        }
        SmallAction(Icons.Default.MyLocation, "ADD AT DRONE POSITION", droneHasPosition, Modifier.fillMaxWidth()) { vm.addRallyAtDrone() }

        points.forEachIndexed { index, point ->
            val selected = point.key == selectedKey
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) HudSurfaceVariant else Color.Transparent)
                    .clickable { vm.selectRally(if (selected) null else point.key) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(if (selected) HudText else RallyUiColor),
                    contentAlignment = Alignment.Center
                ) { Text("R${index + 1}", color = HudBackground, fontWeight = FontWeight.Bold, fontSize = 10.sp) }
                Spacer(Modifier.width(8.dp))
                Text(
                    "%.5f, %.5f".format(Locale.US, point.latitude, point.longitude),
                    color = HudTextMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { vm.setRallyAltitude(point.key, point.altitude - 5f) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Remove, "Lower R${index + 1}", tint = HudText, modifier = Modifier.size(16.dp))
                }
                Text("${point.altitude.roundToInt()} m", color = HudText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                IconButton(onClick = { vm.setRallyAltitude(point.key, point.altitude + 5f) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Add, "Raise R${index + 1}", tint = HudText, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = { vm.deleteRally(point.key) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Delete, "Delete R${index + 1}", tint = HudDanger, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (points.isNotEmpty()) {
            Text(
                "Altitude is the height the drone flies to the point at (above home). ArduPilot only uses rally points " +
                    "within RALLY_LIMIT_KM; RALLY_INCL_HOME decides whether home also counts.",
                color = HudTextMuted, fontSize = 10.sp
            )
        }
    }

    if (confirmClear) {
        HudConfirmDialog(
            icon = Icons.Default.DeleteForever,
            title = "Clear rally points on drone?",
            message = "Deletes the rally points stored on the flight controller. RTL will then always return home. Your points in the app are kept.",
            confirmLabel = "CLEAR",
            confirmColor = HudDanger,
            onConfirm = { confirmClear = false; vm.clearRallyOnVehicle() },
            onDismiss = { confirmClear = false }
        )
    }
}

@Composable
private fun SmallAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    color: Color = HudText,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = HudSurfaceVariant,
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        modifier = modifier.alpha(if (enabled) 1f else 0.4f)
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
        }
    }
}
