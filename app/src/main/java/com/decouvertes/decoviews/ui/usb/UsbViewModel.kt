package com.decouvertes.decoviews.ui.usb

import android.hardware.usb.UsbDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.serial.UsbSerialManager
import com.decouvertes.decoviews.usb.repository.UsbRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class UsbDeviceState(
    val device: UsbDevice,
    val hasPermission: Boolean
)

@HiltViewModel
class UsbViewModel @Inject constructor(
    private val usbRepository: UsbRepository,
    private val usbSerialManager: UsbSerialManager
) : ViewModel() {

    init {
        usbRepository.forceScanAndRequestPermission()
    }

    val usbDevicesState: StateFlow<List<UsbDeviceState>> = combine(
        usbRepository.connectedDevices,
        usbRepository.grantedDevices
    ) { connected, granted ->
        connected.map { device ->
            UsbDeviceState(
                device = device,
                hasPermission = granted.contains(device)
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun requestPermission(device: UsbDevice) {
        usbRepository.requestPermission(device)
    }

    fun refreshDevices() {
        usbRepository.scanForDevices()
    }

    fun connectDevice(device: UsbDevice) {
        // T12 (CP2102N) is routed exclusively to the high-speed serial manager
        if (device.vendorId == 4292 || device.vendorId == 0x10C4) {
            usbSerialManager.connectDevice(device)
        }
    }
}
