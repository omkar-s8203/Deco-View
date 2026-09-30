package com.decouvertes.decoviews.ui.screens

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BatteryUnknown
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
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
import com.decouvertes.decoviews.recording.VideoWatermarker
import com.decouvertes.decoviews.ui.components.*
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel
import com.decouvertes.decoviews.ui.theme.*
import com.decouvertes.decoviews.ui.usb.UsbViewModel
import com.decouvertes.decoviews.ui.video.VideoViewModel
import kotlinx.coroutines.delay

private const val PREFS = "ui_prefs"
private const val KEY_GUIDE_SEEN = "guide_seen"
private const val CONNECT_TIMEOUT_MS = 15_000L

/** Flight actions that need the pilot to confirm before they are sent. */
private enum class PendingAction { TAKEOFF, LAND, RTL, DISCONNECT }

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
    val voiceEnabled by mavlinkViewModel.voiceAlertsEnabled.collectAsState()
    val voiceAvailable by mavlinkViewModel.voiceAlertsAvailable.collectAsState()

    var showControlPanel by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var showGallery by remember { mutableStateOf(false) }
    // Vehicle screen (Data / Control tabs); null = closed
    var vehicleTab by rememberSaveable { mutableStateOf<VehicleTab?>(null) }
    BackHandler(enabled = vehicleTab != null) { vehicleTab = null }
    var pendingAction by remember { mutableStateOf<PendingAction?>(null) }

    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var showGuide by remember { mutableStateOf(!prefs.getBoolean(KEY_GUIDE_SEEN, false)) }

    // --- Feedback messages ---------------------------------------------------
    var message by remember { mutableStateOf<HudMessage?>(null) }
    var messageVisible by remember { mutableStateOf(false) }
    fun show(text: String, kind: HudMessageKind = HudMessageKind.INFO) {
        message = HudMessage(text, kind)
        messageVisible = true
    }
    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        delay(if (current.kind == HudMessageKind.ERROR) 4000 else 2500)
        messageVisible = false
    }

    // --- Connection feedback -------------------------------------------------
    var isConnecting by remember { mutableStateOf(false) }
    var userDisconnected by remember { mutableStateOf(false) }
    var wasConnected by remember { mutableStateOf(droneState.isConnected) }

    LaunchedEffect(isConnecting, droneState.isConnected) {
        if (!isConnecting) return@LaunchedEffect
        if (droneState.isConnected) {
            isConnecting = false
        } else {
            delay(CONNECT_TIMEOUT_MS)
            isConnecting = false
            show("Couldn't connect. Check that the controller is on and paired over Bluetooth.", HudMessageKind.ERROR)
        }
    }
    LaunchedEffect(droneState.isConnected) {
        if (droneState.isConnected && !wasConnected) {
            show("Connected to drone", HudMessageKind.SUCCESS)
        } else if (!droneState.isConnected && wasConnected && !userDisconnected) {
            show("Telemetry link lost", HudMessageKind.ERROR)
        }
        if (!droneState.isConnected) userDisconnected = false
        wasConnected = droneState.isConnected
    }

    val isProcessingVideo by videoViewModel.isProcessingVideo.collectAsState()
    LaunchedEffect(Unit) {
        videoViewModel.videoSaveResults.collect { result ->
            when (result) {
                VideoWatermarker.Result.WATERMARKED -> show("Video saved to gallery", HudMessageKind.SUCCESS)
                VideoWatermarker.Result.SAVED_WITHOUT_WATERMARK -> show("Video saved (watermark couldn't be added)", HudMessageKind.WARNING)
                VideoWatermarker.Result.FAILED -> show("Couldn't save the video", HudMessageKind.ERROR)
            }
        }
    }

    // Elapsed recording time, reset each time a recording starts
    var recordingSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRecording) {
        recordingSeconds = 0L
        while (isRecording) {
            delay(1000)
            recordingSeconds++
        }
    }

    // Shutter flash when a photo is saved
    val flash = remember { Animatable(0f) }
    var flashTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(flashTrigger) {
        if (flashTrigger > 0) {
            flash.snapTo(0.6f)
            flash.animateTo(0f, tween(350))
        }
    }

    // --- Actions ---------------------------------------------------------------
    fun requireLink(): Boolean {
        if (!droneState.isConnected) {
            show("Connect to the drone first: tap CONNECT at the top", HudMessageKind.WARNING)
        }
        return droneState.isConnected
    }

    fun requireVideo(): Boolean {
        if (!isStreaming) show("No video feed. Connect the camera receiver first.", HudMessageKind.WARNING)
        return isStreaming
    }

    fun onLinkChipClick() {
        when {
            isConnecting -> Unit
            !droneState.isConnected -> {
                isConnecting = true
                mavlinkViewModel.connect()
            }
            droneState.isArmed -> pendingAction = PendingAction.DISCONNECT
            else -> {
                userDisconnected = true
                mavlinkViewModel.disconnect()
                show("Disconnected")
            }
        }
    }

    fun runConfirmed(action: PendingAction) {
        when (action) {
            PendingAction.TAKEOFF -> {
                mavlinkViewModel.takeoff()
                show("Takeoff command sent")
            }
            PendingAction.LAND -> {
                mavlinkViewModel.land()
                show("Land command sent")
            }
            PendingAction.RTL -> {
                mavlinkViewModel.rtl()
                show("Return-to-launch command sent")
            }
            PendingAction.DISCONNECT -> {
                userDisconnected = true
                mavlinkViewModel.disconnect()
                show("Disconnected", HudMessageKind.WARNING)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        VideoPreviewRenderer(
            viewModel = videoViewModel,
            modifier = Modifier.fillMaxSize(),
            onPhotoResult = { saved ->
                if (saved) {
                    flashTrigger++
                    show("Photo saved to gallery", HudMessageKind.SUCCESS)
                } else {
                    show("Couldn't save the photo", HudMessageKind.ERROR)
                }
            }
        )

        // Shutter flash
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.White, alpha = flash.value) }
        )

        if (isInPip) {
            if (isRecording) {
                RecordingIndicator(
                    elapsedSeconds = recordingSeconds,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                )
            }
        } else {
            // Tapping empty video area toggles the controls (clean view).
            // Buttons drawn above this layer receive their own taps first.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = {
                            controlsVisible = !controlsVisible
                            if (!controlsVisible) show("Tap anywhere to show the controls")
                        })
                    }
            )

            AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize()) {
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
                }
            }

            if (!isStreaming) {
                NoSignalPanel(
                    usbDevices = usbDevices,
                    onGrant = { usbViewModel.requestPermission(it) },
                    onShowGuide = { showGuide = true },
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                AttitudeIndicator(
                    pitchRad = droneState.pitch,
                    rollRad = droneState.roll,
                    showHorizon = droneState.hasHeartbeat,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 300.dp, height = 200.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(rememberSymmetricSafePadding())
                    .padding(8.dp)
            ) {
                // Live flight data (OSD). Always shown (with placeholders until telemetry
                // connects), stays visible in clean view, and makes room for the status bar,
                // camera sidebar and flight panel when those are shown.
                val osdStart by animateDpAsState(if (controlsVisible && showControlPanel) 100.dp else 0.dp, label = "osdStart")
                val osdTop by animateDpAsState(if (controlsVisible) 56.dp else 0.dp, label = "osdTop")
                val osdEnd by animateDpAsState(if (controlsVisible) 64.dp else 0.dp, label = "osdEnd")
                OsdOverlay(
                    droneState = droneState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = osdStart, top = osdTop, end = osdEnd)
                )

                AnimatedVisibility(
                    visible = controlsVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(Modifier.fillMaxSize()) {
                        TopStatusBar(
                            droneState = droneState,
                            isConnecting = isConnecting,
                            isRecording = isRecording,
                            recordingSeconds = recordingSeconds,
                            isProcessingVideo = isProcessingVideo,
                            panelOpen = showControlPanel,
                            onTogglePanel = { showControlPanel = !showControlPanel },
                            onOpenData = { vehicleTab = VehicleTab.DATA },
                            onOpenControl = { vehicleTab = VehicleTab.CONTROL },
                            onOpenMission = { vehicleTab = VehicleTab.MISSION },
                            onLinkClick = ::onLinkChipClick,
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
                                onArm = {
                                    if (requireLink()) {
                                        val arming = !droneState.isArmed
                                        mavlinkViewModel.arm(arming)
                                        show(if (arming) "Arm command sent" else "Disarm command sent", HudMessageKind.WARNING)
                                    }
                                },
                                onTakeoff = {
                                    if (requireLink()) {
                                        if (droneState.isArmed) pendingAction = PendingAction.TAKEOFF
                                        else show("Arm the drone first: press and hold ARM", HudMessageKind.WARNING)
                                    }
                                },
                                onLand = { if (requireLink()) pendingAction = PendingAction.LAND },
                                onRtl = { if (requireLink()) pendingAction = PendingAction.RTL },
                                onCenterGimbal = {
                                    videoViewModel.centerGimbal()
                                    show("Centering gimbal")
                                }
                            )
                        }

                        CameraSidebar(
                            isRecording = isRecording,
                            lightEnabled = lightEnabled,
                            hasVideo = isStreaming,
                            onToggleLight = { videoViewModel.toggleActionLight() },
                            onPhoto = { if (requireVideo()) videoViewModel.triggerPhotoCapture() },
                            onToggleRecording = {
                                if (requireVideo()) {
                                    val wasRecording = isRecording
                                    videoViewModel.toggleRecording()
                                    if (wasRecording) show("Adding watermark and saving video…")
                                    else show("Recording started")
                                }
                            },
                            onGallery = { showGallery = true },
                            onPip = { videoViewModel.enterPipMode(context) },
                            onRotate = {
                                val next = when (activity?.requestedOrientation) {
                                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                                    else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                }
                                activity?.requestedOrientation = next
                                show(
                                    when (next) {
                                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> "Screen locked to landscape"
                                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> "Screen locked to portrait"
                                        else -> "Screen rotates automatically"
                                    }
                                )
                            },
                            onHelp = { showGuide = true },
                            onVehicleData = { vehicleTab = VehicleTab.DATA },
                            onDroneControl = { vehicleTab = VehicleTab.CONTROL },
                            onMission = { vehicleTab = VehicleTab.MISSION },
                            voiceEnabled = voiceEnabled,
                            voiceAvailable = voiceAvailable,
                            onToggleVoice = {
                                val on = !voiceEnabled
                                mavlinkViewModel.setVoiceAlerts(on)
                                if (!on) show("Voice alerts off")
                            },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }

                // Things the pilot must always see, even in clean view
                if (!controlsVisible && isRecording) {
                    RecordingIndicator(
                        elapsedSeconds = recordingSeconds,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 116.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val battery = droneState.batteryRemainingPercent
                    if (droneState.isConnected && battery in 0..20) {
                        WarningBanner(
                            text = if (battery <= 10) "CRITICAL BATTERY $battery% · LAND NOW"
                            else "LOW BATTERY $battery% · LAND SOON",
                            color = HudDanger
                        )
                    }

                    AnimatedVisibility(
                        visible = messageVisible,
                        enter = slideInVertically { -it / 2 } + fadeIn(),
                        exit = slideOutVertically { -it / 2 } + fadeOut()
                    ) {
                        message?.let { HudToast(it, Modifier.padding(horizontal = 72.dp)) }
                    }
                }
            }
        }

        pendingAction?.let { action ->
            FlightActionDialog(
                action = action,
                onConfirm = {
                    pendingAction = null
                    runConfirmed(action)
                },
                onDismiss = { pendingAction = null }
            )
        }

        if (showGuide) {
            QuickGuideDialog(onDismiss = {
                showGuide = false
                prefs.edit().putBoolean(KEY_GUIDE_SEEN, true).apply()
            })
        }

        // Drawn over the HUD; the video underneath keeps running (and recording)
        // Plain holder (not state): keeps showing the last tab during the exit animation
        val lastVehicleTab = remember { arrayOf(VehicleTab.DATA) }
        vehicleTab?.let { lastVehicleTab[0] = it }
        AnimatedVisibility(
            visible = vehicleTab != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            VehicleScreen(
                tab = vehicleTab ?: lastVehicleTab[0],
                onTabChange = { vehicleTab = it },
                droneState = droneState,
                mavlinkViewModel = mavlinkViewModel,
                isConnecting = isConnecting,
                onConnect = ::onLinkChipClick,
                onBack = { vehicleTab = null }
            )
        }

        if (showGallery) {
            MediaGalleryDialog(onDismiss = { showGallery = false })
        }
    }
}

@Composable
private fun TopStatusBar(
    droneState: DroneState,
    isConnecting: Boolean,
    isRecording: Boolean,
    recordingSeconds: Long,
    isProcessingVideo: Boolean,
    panelOpen: Boolean,
    onTogglePanel: () -> Unit,
    onOpenData: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenMission: () -> Unit,
    onLinkClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Labelled pills so first-time users know where things are
        // Icon-only on narrow (portrait) screens so the status chips keep their room
        val compact = LocalConfiguration.current.screenWidthDp < 600
        PillButton(
            icon = if (panelOpen) Icons.Default.Close else Icons.Default.Flight,
            label = if (panelOpen) "CLOSE" else "FLIGHT",
            active = panelOpen,
            compact = compact,
            onClick = onTogglePanel
        )
        PillButton(icon = Icons.Default.Dashboard, label = "DATA", active = false, compact = compact, onClick = onOpenData)
        PillButton(icon = Icons.Default.Gamepad, label = "CONTROL", active = false, compact = compact, onClick = onOpenControl)
        PillButton(icon = Icons.Default.Map, label = "MISSION", active = false, compact = compact, onClick = onOpenMission)

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusChip(
                icon = if (droneState.isConnected) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                text = when {
                    droneState.isConnected -> "LINK OK"
                    isConnecting -> "CONNECTING…"
                    else -> "CONNECT"
                },
                color = if (droneState.isConnected) HudOk else HudAccent,
                loading = isConnecting,
                onClick = onLinkClick
            )

            if (droneState.isConnected) {
                StatusChip(
                    icon = if (droneState.isArmed) Icons.Default.LockOpen else Icons.Default.Lock,
                    text = if (droneState.isArmed) "ARMED" else "DISARMED",
                    color = if (droneState.isArmed) HudDanger else HudText
                )

                if (!droneState.hasHeartbeat) {
                    StatusChip(icon = Icons.Default.HourglassEmpty, text = "WAITING FOR DRONE", color = HudTextMuted)
                }
            }
        }

        if (isProcessingVideo && !isRecording) {
            StatusChip(icon = Icons.Default.Videocam, text = "SAVING VIDEO", color = HudAccent, loading = true)
        }
        if (isRecording) {
            RecordingIndicator(elapsedSeconds = recordingSeconds)
        }
    }
}

@Composable
private fun PillButton(icon: ImageVector, label: String, active: Boolean, compact: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (active) HudAccent else HudGlass,
        border = BorderStroke(1.dp, if (active) HudAccent else HudGlassBorder),
        modifier = Modifier
            .height(HudControlHeight)
            .widthIn(min = HudControlHeight)
            .semantics { contentDescription = label }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 11.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val tint = if (active) HudBackground else HudText
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            if (!compact) Text(label, style = HudValueSmall, color = tint)
        }
    }
}

@Composable
private fun FlightControlPanel(
    droneState: DroneState,
    onArm: () -> Unit,
    onTakeoff: () -> Unit,
    onLand: () -> Unit,
    onRtl: () -> Unit,
    onCenterGimbal: () -> Unit
) {
    val linked = droneState.isConnected
    Column(
        modifier = Modifier
            .hudGlass(RoundedCornerShape(20.dp), strong = true)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        HoldToConfirmButton(
            onConfirmed = onArm,
            icon = if (droneState.isArmed) Icons.Default.LockOpen else Icons.Default.Lock,
            label = if (droneState.isArmed) "DISARM" else "ARM",
            description = if (droneState.isArmed) "Disarm" else "Arm",
            color = if (droneState.isArmed) HudDanger else HudOk
        )

        HorizontalDivider(color = HudGlassBorder, modifier = Modifier.width(48.dp))

        HudIconButton(
            onClick = onTakeoff,
            icon = Icons.Default.FlightTakeoff,
            description = "Takeoff",
            label = "TAKEOFF",
            dimmed = !linked || !droneState.isArmed
        )
        HudIconButton(
            onClick = onLand,
            icon = Icons.Default.FlightLand,
            description = "Land",
            label = "LAND",
            dimmed = !linked
        )
        HudIconButton(
            onClick = onRtl,
            icon = Icons.Default.Home,
            description = "Return to launch",
            label = "RTL",
            dimmed = !linked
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
private fun FlightActionDialog(action: PendingAction, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    when (action) {
        PendingAction.TAKEOFF -> HudConfirmDialog(
            icon = Icons.Default.FlightTakeoff,
            title = "Take off?",
            message = "The drone will switch to LOITER, climb to 2 m and hover. Make sure the area around it is clear.",
            confirmLabel = "TAKE OFF",
            confirmColor = HudAccent,
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )
        PendingAction.LAND -> HudConfirmDialog(
            icon = Icons.Default.FlightLand,
            title = "Land now?",
            message = "The drone will descend and land where it is right now.",
            confirmLabel = "LAND",
            confirmColor = HudWarn,
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )
        PendingAction.RTL -> HudConfirmDialog(
            icon = Icons.Default.Home,
            title = "Return to launch?",
            message = "The drone will fly back to its home point and land. It may climb first to reach a safe altitude.",
            confirmLabel = "RETURN HOME",
            confirmColor = HudWarn,
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )
        PendingAction.DISCONNECT -> HudConfirmDialog(
            icon = Icons.Default.BluetoothDisabled,
            title = "Disconnect while armed?",
            message = "The drone is armed. After disconnecting you won't see telemetry or be able to send flight commands from this app.",
            confirmLabel = "DISCONNECT",
            confirmColor = HudDanger,
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )
    }
}

@Composable
private fun CameraSidebar(
    isRecording: Boolean,
    lightEnabled: Boolean,
    hasVideo: Boolean,
    onToggleLight: () -> Unit,
    onPhoto: () -> Unit,
    onToggleRecording: () -> Unit,
    onGallery: () -> Unit,
    onPip: () -> Unit,
    onRotate: () -> Unit,
    onHelp: () -> Unit,
    onVehicleData: () -> Unit,
    onDroneControl: () -> Unit,
    onMission: () -> Unit,
    voiceEnabled: Boolean,
    voiceAvailable: Boolean,
    onToggleVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    var moreOpen by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
    ) {
        HudIconButton(
            onClick = onToggleLight,
            icon = if (lightEnabled) Icons.Default.Lightbulb else Icons.Default.LightbulbCircle,
            description = if (lightEnabled) "Turn light off" else "Turn light on",
            label = "LIGHT",
            active = lightEnabled,
            activeColor = HudLight,
            size = 40.dp
        )
        HudIconButton(
            onClick = onPhoto,
            icon = Icons.Default.PhotoCamera,
            description = "Take photo",
            label = "PHOTO",
            dimmed = !hasVideo,
            size = 40.dp
        )

        RecordButton(isRecording = isRecording, dimmed = !hasVideo, onClick = onToggleRecording)

        HudIconButton(
            onClick = onGallery,
            icon = Icons.Default.Collections,
            description = "Gallery",
            label = "GALLERY",
            size = 40.dp
        )

        Box {
            HudIconButton(
                onClick = { moreOpen = true },
                icon = Icons.Default.MoreHoriz,
                description = "More options",
                label = "MORE",
                size = 40.dp
            )
            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                MoreMenuItem(Icons.Default.PictureInPicture, "Picture-in-picture") { moreOpen = false; onPip() }
                MoreMenuItem(Icons.Default.ScreenRotation, "Rotate screen") { moreOpen = false; onRotate() }
                MoreMenuItem(Icons.Default.Dashboard, "Vehicle data") { moreOpen = false; onVehicleData() }
                MoreMenuItem(Icons.Default.Gamepad, "Drone control") { moreOpen = false; onDroneControl() }
                MoreMenuItem(Icons.Default.Map, "Mission planner") { moreOpen = false; onMission() }
                DropdownMenuItem(
                    text = {
                        Text(
                            if (voiceAvailable) "Voice alerts" else "Voice alerts (no speech engine)",
                            color = if (voiceAvailable) HudText else HudTextMuted
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (voiceEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = null,
                            tint = HudAccent
                        )
                    },
                    trailingIcon = {
                        Switch(
                            checked = voiceEnabled,
                            onCheckedChange = null,
                            enabled = voiceAvailable,
                            colors = SwitchDefaults.colors(checkedThumbColor = HudBackground, checkedTrackColor = HudAccent)
                        )
                    },
                    enabled = voiceAvailable,
                    onClick = onToggleVoice
                )
                MoreMenuItem(Icons.AutoMirrored.Filled.HelpOutline, "Quick guide") { moreOpen = false; onHelp() }
            }
        }
    }
}

@Composable
private fun MoreMenuItem(icon: ImageVector, text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = HudText) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = HudAccent) },
        onClick = onClick
    )
}

@Composable
private fun RecordButton(isRecording: Boolean, dimmed: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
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
                            HudDanger.copy(alpha = if (dimmed) 0.4f else 1f),
                            if (isRecording) RoundedCornerShape(5.dp) else CircleShape
                        )
                )
            }
        }
        Text(if (isRecording) "STOP" else "REC", style = HudLabel, color = HudText)
    }
}

@Composable
private fun QuickGuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudSurface,
        icon = {
            Image(
                painter = painterResource(R.drawable.brand_mark),
                contentDescription = null,
                modifier = Modifier.size(40.dp)
            )
        },
        title = { Text("Quick guide", color = HudText, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                GuideRow(Icons.Default.Usb, "Video", "Plug the video receiver into USB and allow access when asked. The live feed appears automatically.")
                GuideRow(Icons.Default.Bluetooth, "Connect", "Tap CONNECT in the top bar to link to the drone's telemetry over Bluetooth.")
                GuideRow(Icons.AutoMirrored.Filled.VolumeUp, "Voice alerts", "The phone announces battery levels, lost link, lost GPS, lost video, mode changes and autopilot failsafes. Turn them on or off under MORE.")
                GuideRow(Icons.Default.Map, "Mission", "Tap MISSION to plan waypoints on the map, write them to the drone and start the mission. Missions can be saved as Mission Planner .waypoints files.")
                GuideRow(Icons.Default.Gamepad, "Drone control", "Tap CONTROL to change flight modes, test motors, calibrate sensors and more.")
                GuideRow(Icons.Default.Dashboard, "Vehicle data", "Tap DATA for full telemetry: GPS, battery, sensor health, EKF, vibration, RC input, mission, ADS-B and autopilot messages.")
                GuideRow(Icons.Default.Flight, "Fly", "Tap FLIGHT to open the flight controls. Press and hold ARM for 1 second to arm. Takeoff, Land and RTL ask before they run.")
                GuideRow(Icons.Default.Videocam, "Capture", "Use PHOTO and REC on the right. Photos and videos are saved to the gallery.")
                GuideRow(Icons.Default.TouchApp, "Clean view", "Tap anywhere on the video to hide or show the buttons. Flight data stays on screen.")
                GuideRow(Icons.Default.Palette, "Colors", "Green means OK, orange means caution, red means danger.")
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = HudAccent, contentColor = HudBackground)
            ) { Text("Got it", fontWeight = FontWeight.Bold) }
        }
    )
}

@Composable
private fun GuideRow(icon: ImageVector, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = HudAccent, modifier = Modifier.size(22.dp))
        Column {
            Text(title, color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            Text(text, color = HudTextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun NoSignalPanel(
    usbDevices: List<com.decouvertes.decoviews.ui.usb.UsbDeviceState>,
    onGrant: (android.hardware.usb.UsbDevice) -> Unit,
    onShowGuide: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .padding(start = 16.dp, end = 88.dp)
            .widthIn(max = 420.dp)
            .hudGlass(RoundedCornerShape(20.dp))
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.VideocamOff, contentDescription = null, tint = HudWarn, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("NO VIDEO SIGNAL", color = HudText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }

        val pending = usbDevices.filter { !it.hasPermission }
        Text(
            if (pending.isEmpty()) "Connect the video receiver via USB"
            else "USB device detected. Allow access to start the feed.",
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
        TextButton(onClick = onShowGuide) {
            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, tint = HudTextMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("How to use this app", color = HudTextMuted)
        }
    }
}
