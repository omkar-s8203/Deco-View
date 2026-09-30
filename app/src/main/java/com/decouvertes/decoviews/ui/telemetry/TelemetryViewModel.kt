package com.decouvertes.decoviews.ui.telemetry

import android.hardware.usb.UsbDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.serial.UsbSerialManager
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import com.decouvertes.decoviews.usb.repository.UsbRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TelemetryViewModel @Inject constructor(
    private val serialManager: UsbSerialManager,
    private val usbRepository: UsbRepository,
    telemetryRepository: TelemetryRepository
) : ViewModel() {

    val droneState: StateFlow<DroneState> = telemetryRepository.droneState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), DroneState())

    init {
        monitorSerialDevices()
    }

    private fun monitorSerialDevices() {
        viewModelScope.launch {
            usbRepository.grantedDevices.collectLatest { devices ->
                val serialDevice = devices.find { isCp2102Device(it) }
                if (serialDevice != null) {
                    serialManager.connectDevice(serialDevice)
                }
            }
        }
    }

    private fun isCp2102Device(device: UsbDevice): Boolean {
        // We accept common serial VIDs for telemetry bridges:
        // 0x10C4: Silicon Labs, 0x0403: FTDI, 0x1A86: CH340, 0x2341: Arduino
        val serialVids = setOf(0x10C4, 4292, 0x0403, 0x1A86, 0x2341)
        return serialVids.contains(device.vendorId)
    }

    override fun onCleared() {
        super.onCleared()
        serialManager.disconnect()
    }
}
