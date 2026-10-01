package com.decouvertes.decoviews

import android.Manifest
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.decouvertes.decoviews.alerts.VoiceAlerts
import com.decouvertes.decoviews.ui.screens.DashboardScreen
import com.decouvertes.decoviews.ui.theme.DecoViewsTheme
import com.decouvertes.decoviews.usb.UsbBroadcastReceiver
import com.decouvertes.decoviews.usb.repository.UsbRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var usbRepository: UsbRepository

    @Inject
    lateinit var voiceAlerts: VoiceAlerts

    private lateinit var usbReceiver: UsbBroadcastReceiver

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }

    private fun checkAndRequestPermissions() {
        // Audio isn't recorded and location isn't needed, so neither is requested.
        val permissions = buildList {
            add(Manifest.permission.CAMERA)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                // Android 12+: Bluetooth needs runtime permissions
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P) {
                // Android 9: saving photos/videos to the gallery needs storage access
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        
        val missingPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            requestPermissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // FPV: keep the display awake while flying and give the video the whole screen.
        // System bars can still be revealed with a swipe from the edge.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        checkAndRequestPermissions()
        voiceAlerts.start()

        usbReceiver = UsbBroadcastReceiver(usbRepository)
        val filter = IntentFilter().apply {
            addAction(UsbRepository.ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // Not exported: the permission result comes from our own PendingIntent and
        // attach/detach are protected system broadcasts, so no other app needs to reach it.
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        usbRepository.scanForDevices()

        setContent {
            DecoViewsTheme {
                // Unified HUD Design: Remove tabs, use full-screen Dashboard
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    DashboardScreen()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        voiceAlerts.setForeground(true)
    }

    override fun onStop() {
        super.onStop()
        voiceAlerts.setForeground(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(usbReceiver)
    }
}
