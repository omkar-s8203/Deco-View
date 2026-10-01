package com.decouvertes.decoviews.usb.repository

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsbRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbManager: UsbManager
) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.decouvertes.decoviews.USB_PERMISSION"
    }

    private val _connectedDevices = MutableStateFlow<List<UsbDevice>>(emptyList())
    val connectedDevices: StateFlow<List<UsbDevice>> = _connectedDevices.asStateFlow()

    private val _grantedDevices = MutableStateFlow<Set<UsbDevice>>(emptySet())
    val grantedDevices: StateFlow<Set<UsbDevice>> = _grantedDevices.asStateFlow()

    init {
        forceScanAndRequestPermission()
    }

    /**
     * Aggressive sweep of the USB bus to find the CP2102N
     */
    fun forceScanAndRequestPermission() {
        val deviceList = usbManager.deviceList
        val connected = deviceList.values.toList()
        _connectedDevices.value = connected
        
        for (device in connected) {
            // Target Silicon Labs CP2102N (VID 4292)
            if (device.vendorId == 4292 || device.vendorId == 0x10C4) {
                if (usbManager.hasPermission(device)) {
                    updateGrantedDevice(device)
                } else {
                    val flags = permissionIntentFlags()
                    val intent = Intent(ACTION_USB_PERMISSION).apply {
                        setPackage(context.packageName)
                        putExtra(UsbManager.EXTRA_DEVICE, device)
                    }
                    val permissionIntent = PendingIntent.getBroadcast(
                        context, 0, intent, flags
                    )
                    usbManager.requestPermission(device, permissionIntent)
                }
            }
        }
    }

    /** The system fills in the result, so the intent must be mutable (a flag that exists from Android 12). */
    private fun permissionIntentFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else PendingIntent.FLAG_UPDATE_CURRENT

    fun scanForDevices() {
        forceScanAndRequestPermission()
    }

    fun requestPermission(device: UsbDevice) {
        if (usbManager.hasPermission(device)) {
            updateGrantedDevice(device)
            return
        }

        val flags = permissionIntentFlags()
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val permissionIntent = PendingIntent.getBroadcast(
            context, 0, intent, flags
        )
        usbManager.requestPermission(device, permissionIntent)
    }

    fun updateGrantedDevice(device: UsbDevice) {
        _grantedDevices.value = _grantedDevices.value + device
    }
    
    fun removeDevice(device: UsbDevice) {
        _grantedDevices.value = _grantedDevices.value - device
    }
}
