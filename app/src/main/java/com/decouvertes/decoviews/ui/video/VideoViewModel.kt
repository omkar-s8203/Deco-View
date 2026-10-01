package com.decouvertes.decoviews.ui.video

import android.content.Context
import android.graphics.Bitmap
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decouvertes.decoviews.recording.MediaRecorder
import com.decouvertes.decoviews.recording.VideoWatermarker
import com.decouvertes.decoviews.repository.VideoRepository
import com.decouvertes.decoviews.serial.UsbSerialManager
import com.decouvertes.decoviews.util.MediaStorageUtils
import com.decouvertes.decoviews.usb.repository.UsbRepository
import com.decouvertes.decoviews.video.H264Decoder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class VideoViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbSerialManager: UsbSerialManager,
    private val h264Decoder: H264Decoder,
    private val usbRepository: UsbRepository,
    val videoRepository: VideoRepository
) : ViewModel() {

    private val recorder = MediaRecorder(context)
    
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _lightEnabled = MutableStateFlow(false)
    val lightEnabled: StateFlow<Boolean> = _lightEnabled.asStateFlow()

    private val _takePhotoTrigger = MutableStateFlow(0L)
    val takePhotoTrigger: StateFlow<Long> = _takePhotoTrigger.asStateFlow()

    val isStreaming: StateFlow<Boolean> = videoRepository.isStreaming
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    val frameCount: StateFlow<Int> = h264Decoder.frameCount

    /** True while a finished recording is being watermarked and saved. */
    val isProcessingVideo: StateFlow<Boolean> = VideoWatermarker.activeJobs
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    /** Emits once per finished recording when it has been saved (or failed). */
    val videoSaveResults: SharedFlow<VideoWatermarker.Result> = VideoWatermarker.results

    init {
        monitorDevices()
        setupDecoderCallbacks()
    }

    private fun setupDecoderCallbacks() {
        h264Decoder.onVideoFormatDetected = { format ->
            Timber.d("DECOVIEW: New video format detected. Track ready.")
            if (_isRecording.value) {
                recorder.addVideoTrack(format)
            }
        }
        h264Decoder.onSampleDecoded = { buffer, info ->
            if (_isRecording.value) {
                recorder.writeSampleData(buffer, info)
            }
        }
    }

    private fun monitorDevices() {
        viewModelScope.launch {
            usbRepository.grantedDevices.collectLatest { devices ->
                val device = devices.find { it.vendorId == 4292 && it.productId == 60000 }
                if (device != null) {
                    usbSerialManager.connectDevice(device)
                } else {
                    usbSerialManager.disconnect()
                }
            }
        }
    }

    fun toggleRecording() {
        if (!isStreaming.value) {
            Timber.w("DECOVIEW: Cannot record without active stream.")
            return
        }
        
        if (_isRecording.value) {
            recorder.stopRecording()?.let { VideoWatermarker.process(context, it) }
            _isRecording.value = false
            Timber.i("DECOVIEW: Recording stopped.")
        } else {
            recorder.startRecording(1280, 720)
            // Immediately provide the current format if it exists
            h264Decoder.currentFormat?.let { 
                Timber.d("DECOVIEW: Re-injecting format for recorder start.")
                recorder.addVideoTrack(it) 
            }
            _isRecording.value = true
            Timber.i("DECOVIEW: Recording started.")
        }
    }

    fun takePhoto(bitmap: Bitmap) {
        if (!isStreaming.value) return
        // No-op here as we use triggerPhotoCapture in the UI
    }

    fun triggerPhotoCapture() {
        if (!isStreaming.value) return
        _takePhotoTrigger.update { System.currentTimeMillis() }
    }

    fun toggleActionLight() {
        _lightEnabled.value = !_lightEnabled.value
        Timber.i("DECOVIEW: Toggling Light UI state to ${_lightEnabled.value}")
        usbSerialManager.toggleFlashlight(_lightEnabled.value)
    }

    fun switchCamera() {
        viewModelScope.launch {
            usbSerialManager.switchCamera(2) // Toggle logic could be added if current state is tracked
        }
    }

    fun centerGimbal() {
        usbSerialManager.centerGimbal()
    }

    fun setCameraImage(brightness: Int, contrast: Int, hue: Int, saturation: Int) {
        usbSerialManager.setCameraAdjustments(brightness, contrast, hue, saturation)
    }

    fun getCapturedMedia(context: Context): List<android.net.Uri> {
        // Simple helper for Gallery
        return emptyList() // Placeholder
    }

    fun enterPipMode(context: Context) {
        if (context is android.app.Activity) {
            // Fixed 16:9 video window; seamless resize off because this is video content
            val params = android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational(16, 9))
                .apply {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) setSeamlessResizeEnabled(false)
                }
                .build()
            context.enterPictureInPictureMode(params)
        }
    }

    fun setSurface(surface: Surface?) {
        h264Decoder.setSurface(surface)
        // Reset format-related state in decoder if surface changed
        if (surface == null) {
            videoRepository.updateStreamingState(false)
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (recorder.isRecording) {
            recorder.stopRecording()?.let { VideoWatermarker.process(context, it) }
        }
        usbSerialManager.disconnect()
        h264Decoder.release()
    }
}
