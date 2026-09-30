package com.decouvertes.decoviews.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.decouvertes.decoviews.usb.repository.UsbRepository

class UsbBroadcastReceiver(
    private val usbRepository: UsbRepository
) : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val device: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

        if (device == null) return

        when (action) {
            UsbRepository.ACTION_USB_PERMISSION -> {
                val permissionGranted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (permissionGranted) {
                    usbRepository.updateGrantedDevice(device)
                }
            }
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                usbRepository.scanForDevices()
            }
            UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                usbRepository.removeDevice(device)
                usbRepository.scanForDevices()
            }
        }
    }
}
