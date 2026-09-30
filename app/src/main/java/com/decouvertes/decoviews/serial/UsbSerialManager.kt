package com.decouvertes.decoviews.serial

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.decouvertes.decoviews.video.H264Decoder
import com.decouvertes.decoviews.logging.ProductionLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsbSerialManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbManager: UsbManager,
    private val h264Decoder: H264Decoder,
    private val logger: ProductionLogger
) {
    @Volatile
    private var serialPort: UsbSerialPort? = null
    private val writeLock = Any()
    private var readJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    private var isRunning = false
    private var needsRetry = false
    private var lastBitrate = 1200 // Default 1.2Mbps

    fun updateBitrateBasedOnRssi(rssi: Int) {
        // Simple adaptive logic:
        // RSSI > 70: 2.0 Mbps (High Quality)
        // RSSI 40-70: 1.2 Mbps (Standard)
        // RSSI < 40: 0.6 Mbps (Low Latency/Stability)
        val targetBitrate = when {
            rssi > 70 -> 2000
            rssi > 40 -> 1200
            else -> 600
        }

        if (targetBitrate != lastBitrate) {
            lastBitrate = targetBitrate
            // AT+VIDEO -m[mode] -p[resolution] -f[fps] -b[bitrate] ...
            // Mode 0, 720p (p2), 15fps, dynamic bitrate
            sendCameraCommand("AT+VIDEO -m0 -p2 -f15 -b$targetBitrate -e1 -g8\r\n")
            Timber.i("ADAPTIVE BITRATE: Signal RSSI $rssi. Adjusting bitrate to ${targetBitrate}kbps")
        }
    }

    fun connectDevice(device: UsbDevice) {
        if (serialPort != null) return

        val driver = UsbSerialProber.getDefaultProber().probeDevice(device) ?: return
        val connection = usbManager.openDevice(driver.device) ?: return

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val port = driver.ports[0]
                    port.open(connection)
                    
                    // 1. Hardware Exclusive Speed: 4,000,000 Baud
                    port.setParameters(4000000, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                    port.dtr = true
                    port.rts = true
                    
                    // 2. Production AT Commands: Lock to 720p @ 15fps
                    val initCmds = listOf(
                        "AT+VIDEO -m0 -p2 -f15 -b1200 -e1 -g8\r\n",
                        "AT+AE -o0 -i1 -h1 -r0\r\n",
                        "AT+AEM -a0 -b0 -c0 -d0 -e0 -f1024 -g1024 -h1024\r\n",
                        "AT+SWITCH -e1\r\n"
                    )
                    for (cmd in initCmds) {
                        port.write(cmd.toByteArray(), 100)
                        delay(50)
                    }

                    serialPort = port
                    Timber.i("USB DIAGNOSTIC: T12 Protocol Active.")
                    logger.logCamera("T12 Serial Link Opened at 4Mbps. Initialization successful.")
                    
                    startCommunicationLoop()
                }
            } catch (e: Exception) {
                Timber.e(e, "USB DIAGNOSTIC: Failed to open T12 hardware link")
                logger.logCamera("Failed to open T12 Serial link", e)
                disconnect()
            }
        }
    }

    private fun startCommunicationLoop() {
        if (isRunning) return
        isRunning = true
        
        readJob = scope.launch {
            val port = serialPort ?: return@launch
            val readBuffer = ByteArray(2048)
            
            while (isActive && isRunning) {
                try {
                    // 3. APK-Matched Handshake: FF 02 00 [55/00] 00 A5
                    val pollPacket = byteArrayOf(
                        0xFF.toByte(), 0x02, 0x00, 
                        if (needsRetry) 0x00 else 0x55.toByte(), 
                        0x00, 0xA5.toByte()
                    )
                    synchronized(writeLock) { port.write(pollPacket, 100) } // Lowered write timeout for speed

                    // 4. Strict 512-Byte Alignment
                    val bytesRead = port.read(readBuffer, 20)
                    
                    if (bytesRead == 512 && readBuffer[0] == 0xFF.toByte()) {
                        needsRetry = false
                        
                        val payloadLen = ((readBuffer[1].toInt() and 0xFF) shl 8) or (readBuffer[2].toInt() and 0xFF)
                        val limitedLen = if (payloadLen > 508) 508 else payloadLen
                        
                        val type = readBuffer[3].toInt() and 0xFF
                        if (type == 0xA5) { // Video Data
                            h264Decoder.parseAndFeedBytes(readBuffer, 4, limitedLen)
                        }
                    } else if (bytesRead > 0) {
                        needsRetry = true
                    }
                } catch (e: Exception) {
                    break
                }
            }
            isRunning = false
        }
    }

    /**
     * Reusable function to wrap AT Commands in the Proprietary Header.
     * Runs on the IO scope (never the UI thread: a USB write can block for up to a second)
     * and shares [writeLock] with the video poll loop so packets never interleave.
     */
    private fun sendCameraCommand(commandString: String) {
        val port = serialPort ?: run {
            Timber.w("Cannot send command: Serial port is not open.")
            return
        }

        scope.launch { writeCameraCommand(port, commandString) }
    }

    private fun writeCameraCommand(port: UsbSerialPort, commandString: String) {
        try {
            val commandBytes = commandString.toByteArray(Charsets.US_ASCII)
            val packet = ByteArray(5 + 1 + commandBytes.size)

            packet[0] = 0xFF.toByte() // Header
            packet[1] = 0x02.toByte() // Route
            packet[2] = 0x00.toByte()
            packet[3] = 0x55.toByte() // Sync
            packet[4] = commandBytes.size.toByte() // Length
            packet[5] = 0xA5.toByte() // 0xA5 (-91) = Camera Command Type

            System.arraycopy(commandBytes, 0, packet, 6, commandBytes.size)

            synchronized(writeLock) { port.write(packet, 1000) }
            Timber.i("DECOVIEW COMMAND SENT: ${commandString.trim()}")
        } catch (e: Exception) {
            Timber.e(e, "Failed to send camera command: $commandString")
        }
    }

    fun toggleFlashlight(enabled: Boolean) {
        sendCameraCommand(if (enabled) "AT+LED -e1\r\n" else "AT+LED -e0\r\n")
    }

    /**
     * Switch between camera 1 and camera 2.
     * @param cameraIndex 1 or 2
     */
    fun switchCamera(cameraIndex: Int) {
        sendCameraCommand("AT+SWITCH -e$cameraIndex\r\n")
    }

    /**
     * Center the gimbal.
     */
    fun centerGimbal() {
        sendCameraCommand("AT+ANGLE -C1\r\n")
    }

    /**
     * Adjust camera image parameters.
     * Valid ranges are typically 0 to 100.
     */
    fun setCameraAdjustments(brightness: Int, contrast: Int, hue: Int, saturation: Int) {
        sendCameraCommand("AT+CSC -l$brightness -c$contrast -h$hue -s$saturation\r\n")
    }

    fun disconnect() {
        isRunning = false
        readJob?.cancel()
        try { serialPort?.close() } catch (e: Exception) {}
        serialPort = null
        h264Decoder.release()
    }
}
