package com.decouvertes.decoviews.camera

import android.content.Context
import android.hardware.usb.UsbDevice
import android.view.Surface
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.decouvertes.decoviews.repository.VideoRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UvcCameraManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val videoRepository: VideoRepository
) {
    private var cameraHelper: ICameraHelper? = null
    private var currentSurface: Surface? = null
    private var isConnecting = false

    fun initCamera() {
        if (cameraHelper == null) {
            cameraHelper = CameraHelper()
            cameraHelper?.setStateCallback(stateCallback)
            Timber.i("UVC DIAGNOSTIC: UvcCameraManager initialized.")
        }
    }

    fun setSurface(surface: Surface?) {
        this.currentSurface = surface
        val helper = cameraHelper
        if (helper != null) {
            if (surface != null) {
                Timber.i("UVC DIAGNOSTIC: Binding surface to UVC stream.")
                helper.addSurface(surface, false)
                if (helper.isCameraOpened) {
                    helper.startPreview()
                }
            } else {
                Timber.i("UVC DIAGNOSTIC: Removing surface from UVC stream.")
                helper.removeSurface(null)
            }
        }
    }

    fun connectDevice(device: UsbDevice) {
        if (isConnecting) return
        isConnecting = true
        initCamera()
        Timber.i("UVC DIAGNOSTIC: Attempting to connect UVC Device: ${device.deviceName} (VID: ${device.vendorId})")
        cameraHelper?.selectDevice(device)
    }

    fun release() {
        cameraHelper?.release()
        cameraHelper = null
        isConnecting = false
        videoRepository.updateStreamingState(false)
        videoRepository.updateResolution(0, 0)
        Timber.i("UVC DIAGNOSTIC: UvcCameraManager released.")
    }

    private val stateCallback = object : ICameraHelper.StateCallback {
        override fun onAttach(device: UsbDevice?) {
            Timber.i("UVC DIAGNOSTIC: Device attached natively: ${device?.deviceName}")
        }

        override fun onDeviceOpen(device: UsbDevice?, isFirstOpen: Boolean) {
            Timber.i("UVC DIAGNOSTIC: Device opened natively. Opening camera...")
            cameraHelper?.openCamera()
        }

        override fun onCameraOpen(device: UsbDevice?) {
            Timber.i("UVC DIAGNOSTIC: Camera Opened. Starting Preview...")
            
            if (currentSurface != null) {
                cameraHelper?.addSurface(currentSurface, false)
            }
            
            cameraHelper?.startPreview()
            
            cameraHelper?.previewSize?.let { size ->
                Timber.i("UVC DIAGNOSTIC: Resolution negotiated: ${size.width}x${size.height}")
                videoRepository.updateResolution(size.width, size.height)
            }
            videoRepository.updateStreamingState(true)
            isConnecting = false
        }

        override fun onCameraClose(device: UsbDevice?) {
            Timber.i("UVC DIAGNOSTIC: Camera Closed.")
            videoRepository.updateStreamingState(false)
            isConnecting = false
        }

        override fun onDeviceClose(device: UsbDevice?) {
            Timber.i("UVC DIAGNOSTIC: Device Closed.")
            isConnecting = false
        }

        override fun onDetach(device: UsbDevice?) {
            Timber.i("UVC DIAGNOSTIC: Device Detached.")
            videoRepository.updateStreamingState(false)
            isConnecting = false
        }

        override fun onCancel(device: UsbDevice?) {
            Timber.w("UVC DIAGNOSTIC: Connection Canceled.")
            isConnecting = false
        }
    }
}
