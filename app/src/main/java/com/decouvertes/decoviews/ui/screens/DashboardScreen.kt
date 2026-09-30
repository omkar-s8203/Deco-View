package com.decouvertes.decoviews.ui.screens

import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.hilt.navigation.compose.hiltViewModel
import com.decouvertes.decoviews.R
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.ui.components.*
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel
import com.decouvertes.decoviews.ui.theme.*
import com.decouvertes.decoviews.ui.usb.UsbViewModel
import com.decouvertes.decoviews.ui.video.VideoViewModel
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    usbViewModel: UsbViewModel = hiltViewModel(),
    videoViewModel: VideoViewModel = hiltViewModel(),
    mavlinkViewModel: MavlinkViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity

    var isInPip by remember { mutableStateOf(activity?.isInPictureInPictureMode ?: false) }

    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            isInPip = info.isInPictureInPictureMode
        }
        activity?.addOnPictureInPictureModeChangedListener(listener)
        onDispose {
            activity?.removeOnPictureInPictureModeChangedListener(listener)
        }
    }

    val usbDevices by usbViewModel.usbDevicesState.collectAsState()
    val isRecording by videoViewModel.isRecording.collectAsState()
    val lightEnabled by videoViewModel.lightEnabled.collectAsState()
    val isStreaming by videoViewModel.isStreaming.collectAsState()
    val droneState by mavlinkViewModel.droneState.collectAsState()

    var showControlPanel by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }

    // Elapsed recording time, reset each time a recording starts
    var recordingSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRecording) {
        recordingSeconds = 0L
        while (isRecording) {
            delay(1000)
            recordingSeconds++
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        VideoPreviewRenderer(
            viewModel = videoViewModel,
            modifier = Modifier.fillMaxSize()
        )

        if (isInPip) {
            if (isRecording) {
                RecordingIndicator(
                    elapsedSeconds = recordingSeconds,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                )
            }
        } else {
            // Scrims keep overlays legible over bright video
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
            )

            if (!isStreaming) {
                NoSignalPanel(
                    usbDevices = usbDevices,
                    onGrant = { usbViewModel.requestPermission(it) },
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                AttitudeIndicator(
                    pitchRad = droneState.pitch,
                    rollRad = droneState.roll,
                    showHorizon = droneState.hasHeartbeat,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 260.dp, height = 180.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(8.dp)
            ) {
                TopStatusBar(
                    droneState = droneState,
                    isRecording = isRecording,
                    recordingSeconds = recordingSeconds,
                    panelOpen = showControlPanel,
                    onTogglePanel = { showControlPanel = !showControlPanel },
                    onToggleLink = {
                        if (droneState.isConnected) mavlinkViewModel.disconnect() else mavlinkViewModel.connect()
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(end = 64.dp) // leave room for the camera sidebar
                )

                AnimatedVisibility(
                    visible = showControlPanel,
                    enter = slideInHorizontally { -it } + fadeIn(),
                    exit = slideOutHorizontally { -it } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(top = 56.dp, bottom = 80.dp)
                ) {
                    FlightControlPanel(
                        droneState = droneState,
                        mavlinkViewModel = mavlinkViewModel,
                        onCenterGimbal = { videoViewModel.centerGimbal() }
                    )
                }

                BottomTelemetry(
                    droneState = droneState,
                    modifier = Modifier.align(Alignment.BottomStart)
                )

                CameraSidebar(
                    isRecording = isRecording,
                    lightEnabled = lightEnabled,
                    onToggleLight = { videoViewModel.toggleActionLight() },
                    onPhoto = { videoViewModel.triggerPhotoCapture() },
                    onToggleRecording = { videoViewModel.toggleRecording() },
                    onPip = { videoViewModel.enterPipMode(context) },
                    onRotate = {
                        val current = activity?.requestedOrientation
                        // Cycle through: Auto (Follow System) -> Landscape -> Portrait
                        activity?.requestedOrientation = when (current) {
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                            else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        }
                    },
                    onGallery = { showGallery = true },
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }
        }

        if (showGallery) {
            MediaGalleryDialog(onDismiss = { showGallery = false })
        }
    }
}

@Composable
private fun TopStatusBar(
    droneState: DroneState,
    isRecording: Boolean,
    recordingSeconds: Long,
    panelOpen: Boolean,
    onTogglePanel: () -> Unit,
    onToggleLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HudIconButton(
            onClick = onTogglePanel,
            icon = if (panelOpen) Icons.Default.Close else Icons.Default.Flight,
            description = if (panelOpen) "Hide flight controls" else "Show flight controls",
            active = panelOpen,
            size = 44.dp
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusChip(
                icon = if (droneState.isConnected) Icons.Default.BluetoothConnected else Icons.Default.BluetoothDisabled,
                text = if (droneState.isConnected) "LINK" else "CONNECT",
                color = if (droneState.isConnected) HudOk else HudAccent,
                onClick = onToggleLink
            )

            if (droneState.isConnected) {
                StatusChip(
                    icon = if (droneState.isArmed) Icons.Default.LockOpen else Icons.Default.Lock,
                    text = if (droneState.isArmed) "ARMED" else "DISARMED",
                    color = if (droneState.isArmed) HudDanger else HudText
                )

                if (droneState.hasHeartbeat) {
                    StatusChip(
                        icon = Icons.Default.Navigation,
                        text = droneState.flightMode,
                        color = HudWarn
                    )
                } else {
                    StatusChip(icon = Icons.Default.HourglassEmpty, text = "NO HEARTBEAT", color = HudTextMuted)
                }

                val battery = droneState.batteryRemainingPercent
                val batteryColor = when {
                    battery < 0 -> HudTextMuted
                    battery <= 20 -> HudDanger
                    battery <= 40 -> HudWarn
                    else -> HudOk
                }
                StatusChip(
                    icon = when {
                        battery < 0 -> Icons.Default.BatteryUnknown
                        battery <= 20 -> Icons.Default.BatteryAlert
                        battery <= 60 -> Icons.Default.Battery4Bar
                        else -> Icons.Default.BatteryFull
                    },
                    text = buildString {
                        append("%.1fV".format(droneState.batteryVoltage))
                        if (battery >= 0) append(" $battery%")
                    },
                    color = batteryColor
                )

                StatusChip(
                    icon = Icons.Default.SatelliteAlt,
                    text = "${droneState.satelliteCount} ${gpsFixLabel(droneState.gpsFixType)}",
                    color = when {
                        droneState.gpsFixType >= 3 && droneState.satelliteCount >= 6 -> HudOk
                        droneState.gpsFixType >= 2 -> HudWarn
                        else -> HudDanger
                    }
                )

                StatusChip(
                    icon = Icons.Default.SignalCellularAlt,
                    text = "${droneState.rssi}",
                    color = if (droneState.rssi > 30) HudOk else HudDanger
                )
            }
        }

        if (isRecording) {
            RecordingIndicator(elapsedSeconds = recordingSeconds)
        }
    }
}

private fun gpsFixLabel(fixType: Int) = when {
    fixType >= 3 -> "3D"
    fixType == 2 -> "2D"
    else -> "NO FIX"
}

@Composable
private fun FlightControlPanel(
    droneState: DroneState,
    mavlinkViewModel: MavlinkViewModel,
    onCenterGimbal: () -> Unit
) {
    Column(
        modifier = Modifier
            .hudGlass(RoundedCornerShape(20.dp), strong = true)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        HoldToConfirmButton(
            onConfirmed = { mavlinkViewModel.arm(!droneState.isArmed) },
            icon = if (droneState.isArmed) Icons.Default.LockOpen else Icons.Default.Lock,
            label = if (droneState.isArmed) "DISARM" else "ARM",
            description = if (droneState.isArmed) "Disarm" else "Arm",
            color = if (droneState.isArmed) HudDanger else HudOk
        )

        HorizontalDivider(color = HudGlassBorder, modifier = Modifier.width(48.dp))

        HudIconButton(
            onClick = { mavlinkViewModel.takeoff() },
            icon = Icons.Default.FlightTakeoff,
            description = "Takeoff",
            label = "TAKEOFF",
            enabled = droneState.isArmed
        )
        HudIconButton(
            onClick = { mavlinkViewModel.land() },
            icon = Icons.Default.FlightLand,
            description = "Land",
            label = "LAND"
        )
        HudIconButton(
            onClick = { mavlinkViewModel.rtl() },
            icon = Icons.Default.Home,
            description = "Return to launch",
            label = "RTL"
        )
        HudIconButton(
            onClick = onCenterGimbal,
            icon = Icons.Default.FilterCenterFocus,
            description = "Center gimbal",
            label = "GIMBAL"
        )
    }
}

@Composable
private fun BottomTelemetry(droneState: DroneState, modifier: Modifier = Modifier) {
    if (!droneState.isConnected) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        TelemetryTile(label = "ALT", value = "%.1f".format(droneState.altitude), unit = "m")
        TelemetryTile(label = "SPD", value = "%.1f".format(droneState.groundSpeed), unit = "m/s")
        Column(
            modifier = Modifier
                .hudGlass()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                "P %+4.0f°".format(Math.toDegrees(droneState.pitch.toDouble())),
                style = HudValueSmall,
                color = HudTextMuted
            )
            Text(
                "R %+4.0f°".format(Math.toDegrees(droneState.roll.toDouble())),
                style = HudValueSmall,
                color = HudTextMuted
            )
        }
    }
}

@Composable
private fun CameraSidebar(
    isRecording: Boolean,
    lightEnabled: Boolean,
    onToggleLight: () -> Unit,
    onPhoto: () -> Unit,
    onToggleRecording: () -> Unit,
    onPip: () -> Unit,
    onRotate: () -> Unit,
    onGallery: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    ) {
        HudIconButton(
            onClick = onToggleLight,
            icon = if (lightEnabled) Icons.Default.Lightbulb else Icons.Default.LightbulbCircle,
            description = if (lightEnabled) "Turn light off" else "Turn light on",
            active = lightEnabled,
            activeColor = HudLight,
            size = 44.dp
        )
        HudIconButton(
            onClick = onPhoto,
            icon = Icons.Default.PhotoCamera,
            description = "Take photo",
            size = 44.dp
        )

        RecordButton(isRecording = isRecording, onClick = onToggleRecording)

        HudIconButton(
            onClick = onGallery,
            icon = Icons.Default.Collections,
            description = "Gallery",
            size = 44.dp
        )
        HudIconButton(
            onClick = onPip,
            icon = Icons.Default.PictureInPicture,
            description = "Picture in picture",
            size = 44.dp
        )
        HudIconButton(
            onClick = onRotate,
            icon = Icons.Default.ScreenRotation,
            description = "Rotate screen",
            size = 44.dp
        )
    }
}

@Composable
private fun RecordButton(isRecording: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = HudGlass,
        border = BorderStroke(3.dp, if (isRecording) HudDanger else HudText),
        modifier = Modifier
            .size(60.dp)
            .semantics { contentDescription = if (isRecording) "Stop recording" else "Start recording" }
    ) {
        Box(contentAlignment = Alignment.Center) {
            // Circle when idle, rounded square when recording (camera-app convention)
            Box(
                Modifier
                    .size(if (isRecording) 22.dp else 44.dp)
                    .background(
                        HudDanger,
                        if (isRecording) RoundedCornerShape(5.dp) else CircleShape
                    )
            )
        }
    }
}

@Composable
private fun NoSignalPanel(
    usbDevices: List<com.decouvertes.decoviews.ui.usb.UsbDeviceState>,
    onGrant: (android.hardware.usb.UsbDevice) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .padding(horizontal = 72.dp)
            .hudGlass(RoundedCornerShape(20.dp))
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.brand_wordmark),
            contentDescription = "Decouvertes",
            modifier = Modifier
                .widthIn(max = 280.dp)
                .fillMaxWidth()
        )
        HorizontalDivider(color = HudGlassBorder, modifier = Modifier.padding(vertical = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.VideocamOff, contentDescription = null, tint = HudWarn, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("NO VIDEO SIGNAL", color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }

        val pending = usbDevices.filter { !it.hasPermission }
        Text(
            if (pending.isEmpty()) "Connect the video receiver via USB"
            else "USB device detected — allow access to start the feed",
            color = HudTextMuted,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
        pending.forEach { state ->
            Button(
                onClick = { onGrant(state.device) },
                colors = ButtonDefaults.buttonColors(containerColor = HudAccent, contentColor = HudBackground),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("GRANT USB ACCESS", fontWeight = FontWeight.Bold)
            }
        }
    }
}
