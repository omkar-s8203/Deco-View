package com.decouvertes.decoviews.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.ui.components.StatusChip
import com.decouvertes.decoviews.ui.components.rememberSymmetricSafePadding
import com.decouvertes.decoviews.ui.mission.MissionPlannerContent
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel
import com.decouvertes.decoviews.ui.theme.*

enum class VehicleTab(val label: String, val icon: ImageVector) {
    DATA("Data", Icons.Default.Dashboard),
    CONTROL("Control", Icons.Default.Gamepad),
    MISSION("Mission", Icons.Default.Map)
}

/** Full-screen vehicle page with Data (telemetry), Control (commands) and Mission (planner) tabs. */
@Composable
fun VehicleScreen(
    tab: VehicleTab,
    onTabChange: (VehicleTab) -> Unit,
    droneState: DroneState,
    mavlinkViewModel: MavlinkViewModel,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onBack: () -> Unit
) {
    val live = droneState.isConnected
    // Collected here (not on the camera screen) so the HUD doesn't recompose for diagnostics
    val details by mavlinkViewModel.details.collectAsState()

    Surface(modifier = Modifier.fillMaxSize(), color = HudBackground) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(rememberSymmetricSafePadding())) {
            // Landscape / tablets: back, title, tabs and link status share one row to save height
            val wide = maxWidth >= 600.dp
            Column(Modifier.fillMaxSize()) {
                val backButton: @Composable () -> Unit = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to camera", tint = HudText)
                    }
                }
                val title: @Composable (Modifier) -> Unit = { m ->
                    Text(
                        "Vehicle",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = HudText,
                        modifier = m
                    )
                }
                val linkChip: @Composable () -> Unit = {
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
                val tabs: @Composable (Modifier) -> Unit = { m ->
                    TabRow(
                        selectedTabIndex = tab.ordinal,
                        containerColor = HudBackground,
                        contentColor = HudAccent,
                        divider = { if (!wide) HorizontalDivider(color = HudOutline) },
                        modifier = m
                    ) {
                        VehicleTab.entries.forEach { t ->
                            LeadingIconTab(
                                selected = t == tab,
                                onClick = { onTabChange(t) },
                                text = { Text(t.label.uppercase(), fontWeight = FontWeight.Bold, maxLines = 1) },
                                icon = { Icon(t.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                                selectedContentColor = HudAccent,
                                unselectedContentColor = HudTextMuted
                            )
                        }
                    }
                }

                if (wide) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        backButton()
                        title(Modifier.padding(end = 16.dp))
                        tabs(Modifier.weight(1f))
                        Spacer(Modifier.width(16.dp))
                        linkChip()
                    }
                    HorizontalDivider(color = HudOutline)
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        backButton()
                        title(Modifier.weight(1f))
                        linkChip()
                    }
                    tabs(Modifier.fillMaxWidth())
                }

                if (!live && tab != VehicleTab.MISSION) {
                    Text(
                        if (tab == VehicleTab.DATA) "Not connected. Values will appear once the telemetry link is up."
                        else "Not connected. Connect to the drone to send commands.",
                        color = HudWarn,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                when (tab) {
                    VehicleTab.DATA -> VehicleDataContent(droneState, details)
                    VehicleTab.CONTROL -> DroneControlContent(droneState, details, mavlinkViewModel)
                    VehicleTab.MISSION -> MissionPlannerContent(droneState, details)
                }
            }
        }
    }
}
