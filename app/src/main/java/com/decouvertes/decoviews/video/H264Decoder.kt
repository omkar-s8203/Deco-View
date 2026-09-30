package com.decouvertes.decoviews.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.decouvertes.decoviews.repository.VideoRepository
import com.decouvertes.decoviews.logging.ProductionLogger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class H264Decoder @Inject constructor(
    private val videoRepository: VideoRepository,
    private val logger: ProductionLogger
) {
    private var mediaCodec: MediaCodec? = null
    private var isConfigured = false
    private var hasReceivedKeyframe = false
    
    private var decoderJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val buffer = ByteArray(2 * 1024 * 1024)
    private var bufferLength = 0

    private var spsBytes: ByteArray? = null
    private var ppsBytes: ByteArray? = null
    private var targetSurface: Surface? = null
    
    private val _frameCount = MutableStateFlow(0)
    val frameCount: StateFlow<Int> = _frameCount.asStateFlow()

    var currentFormat: MediaFormat? = null
    var onSampleDecoded: ((ByteBuffer, MediaCodec.BufferInfo) -> Unit)? = null
    var onVideoFormatDetected: ((MediaFormat) -> Unit)? = null

    fun setSurface(surface: Surface?) {
        this.targetSurface = surface
        if (surface == null) {
            release()
        }
    }

    fun parseAndFeedBytes(data: ByteArray, length: Int) {
        if (targetSurface == null) return

        if (bufferLength + length > buffer.size) {
            bufferLength = 0
            hasReceivedKeyframe = false
        }

        System.arraycopy(data, 0, buffer, bufferLength, length)
        bufferLength += length

        var searchIndex = 0
        while (searchIndex < bufferLength - 3) {
            if (buffer[searchIndex] == 0x00.toByte() && buffer[searchIndex + 1] == 0x00.toByte()) {
                var startCodeLength = 0
                if (buffer[searchIndex + 2] == 0x01.toByte()) {
                    startCodeLength = 3
                } else if (buffer[searchIndex + 2] == 0x00.toByte() && buffer[searchIndex + 3] == 0x01.toByte()) {
                    startCodeLength = 4
                }

                if (startCodeLength > 0) {
                    if (searchIndex > 0) {
                        val nal = ByteArray(searchIndex)
                        System.arraycopy(buffer, 0, nal, 0, searchIndex)
                        processNalUnit(nal)

                        val remaining = bufferLength - searchIndex
                        System.arraycopy(buffer, searchIndex, buffer, 0, remaining)
                        bufferLength = remaining
                        searchIndex = 0
                    } else {
                        searchIndex += startCodeLength
                    }
                } else {
                    searchIndex++
                }
            } else {
                searchIndex++
            }
        }
    }

    private fun processNalUnit(nalUnit: ByteArray) {
        val startCodeLen = if (nalUnit[2] == 0x00.toByte()) 4 else 3
        if (nalUnit.size <= startCodeLen) return
        val nalType = nalUnit[startCodeLen].toInt() and 0x1F

        when (nalType) {
            7 -> {
                if (spsBytes == null) {
                    spsBytes = nalUnit
                    attemptConfiguration()
                }
            }
            8 -> {
                if (ppsBytes == null) {
                    ppsBytes = nalUnit
                    attemptConfiguration()
                }
            }
            5 -> {
                hasReceivedKeyframe = true
                if (isConfigured) feedDecoder(nalUnit)
            }
            else -> {
                if (isConfigured && hasReceivedKeyframe) {
                    feedDecoder(nalUnit)
                }
            }
        }
    }

    private fun attemptConfiguration() {
        if (isConfigured || spsBytes == null || ppsBytes == null || targetSurface == null) return
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(spsBytes))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(ppsBytes))
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024)

            currentFormat = format
            onVideoFormatDetected?.invoke(format)

            mediaCodec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            mediaCodec?.configure(format, targetSurface, null, 0)
            mediaCodec?.start()
            isConfigured = true
            logger.logCamera("H.264 Decoder configured and started with SPS/PPS headers.")
            startOutputDrainer()
        } catch (e: Exception) {
            Timber.e(e, "H264: Decoder config failed")
            logger.logCamera("H.264 Decoder configuration failed", e)
        }
    }

    private fun feedDecoder(frame: ByteArray) {
        val codec = mediaCodec ?: return
        try {
            val startCodeLen = if (frame.size > 3 && frame[2] == 0x00.toByte()) 4 else 3
            val nalType = frame[startCodeLen].toInt() and 0x1F
            
            // SPS(7), PPS(8), and IDR(5) are all critical for starting a stream/recording
            val isHeaderOrKeyframe = nalType == 7 || nalType == 8 || nalType == 5
            val flags = if (isHeaderOrKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0

            val index = codec.dequeueInputBuffer(10000)
            if (index >= 0) {
                val inputBuffer = codec.getInputBuffer(index)
                inputBuffer?.clear()
                inputBuffer?.put(frame)
                
                val info = MediaCodec.BufferInfo()
                info.set(0, frame.size, System.nanoTime() / 1000, flags)
                
                onSampleDecoded?.invoke(ByteBuffer.wrap(frame), info)
                codec.queueInputBuffer(index, 0, frame.size, info.presentationTimeUs, info.flags)
            }
        } catch (e: Exception) { }
    }

    private fun startOutputDrainer() {
        decoderJob = scope.launch {
            val codec = mediaCodec ?: return@launch
            val info = MediaCodec.BufferInfo()
            while (isActive && isConfigured) {
                try {
                    val index = codec.dequeueOutputBuffer(info, 10000)
                    if (index >= 0) {
                        codec.releaseOutputBuffer(index, true)
                        if (_frameCount.value == 0) {
                            videoRepository.updateStreamingState(true)
                            videoRepository.updateResolution(1280, 720)
                        }
                        _frameCount.value++
                    }
                } catch (e: Exception) { break }
            }
        }
    }

    fun release() {
        isConfigured = false
        hasReceivedKeyframe = false
        decoderJob?.cancel()
        try {
            mediaCodec?.stop()
            mediaCodec?.release()
        } catch (e: Exception) {
        } finally {
            mediaCodec = null
            bufferLength = 0
            spsBytes = null
            ppsBytes = null
            currentFormat = null
            _frameCount.value = 0
            videoRepository.updateStreamingState(false)
        }
    }
}
