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
import kotlinx.coroutines.flow.update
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

    private val lock = Any()
    private val buffer = ByteArray(2 * 1024 * 1024)
    private var bufferLength = 0
    private var scanIndex = 0
    private val sampleInfo = MediaCodec.BufferInfo()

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

    /**
     * Appends [length] bytes of Annex-B H.264 from [data] at [offset] and feeds every
     * complete NAL unit to the decoder. Called from the USB read thread; synchronized
     * with [release] so a surface change can't pull the buffer out from under it.
     * NAL units are handed to the decoder straight from the reassembly buffer (no copies).
     */
    fun parseAndFeedBytes(data: ByteArray, offset: Int, length: Int) {
        synchronized(lock) { parseLocked(data, offset, length) }
    }

    private fun parseLocked(data: ByteArray, offset: Int, length: Int) {
        if (targetSurface == null) return

        if (bufferLength + length > buffer.size) {
            bufferLength = 0
            scanIndex = 0
            hasReceivedKeyframe = false
        }

        System.arraycopy(data, offset, buffer, bufferLength, length)
        bufferLength += length

        // buffer[0] starts the NAL being assembled; look for the next start code, resuming
        // where the previous call stopped instead of rescanning the whole NAL each time.
        var searchIndex = scanIndex
        while (searchIndex < bufferLength - 3) {
            if (buffer[searchIndex] == ZERO && buffer[searchIndex + 1] == ZERO) {
                val startCodeLength = when {
                    buffer[searchIndex + 2] == ONE -> 3
                    buffer[searchIndex + 2] == ZERO && buffer[searchIndex + 3] == ONE -> 4
                    else -> 0
                }
                if (startCodeLength > 0) {
                    if (searchIndex > 0) {
                        // buffer[0, searchIndex) is a complete NAL unit
                        processNalUnit(searchIndex)

                        val remaining = bufferLength - searchIndex
                        System.arraycopy(buffer, searchIndex, buffer, 0, remaining)
                        bufferLength = remaining
                    }
                    // Skip the start code at the head of the buffer
                    searchIndex = if (searchIndex > 0) startCodeLength else searchIndex + startCodeLength
                    continue
                }
            }
            searchIndex++
        }
        scanIndex = searchIndex
    }

    /** Handles the NAL unit in buffer[0, length) (including its start code). */
    private fun processNalUnit(length: Int) {
        if (length < 4) return
        val startCodeLen = if (buffer[2] == ZERO) 4 else 3
        if (length <= startCodeLen) return
        val nalType = buffer[startCodeLen].toInt() and 0x1F

        when (nalType) {
            7 -> {
                if (spsBytes == null) {
                    spsBytes = buffer.copyOf(length)
                    attemptConfiguration()
                }
            }
            8 -> {
                if (ppsBytes == null) {
                    ppsBytes = buffer.copyOf(length)
                    attemptConfiguration()
                }
            }
            5 -> {
                hasReceivedKeyframe = true
                if (isConfigured) feedDecoder(length, nalType)
            }
            else -> {
                if (isConfigured && hasReceivedKeyframe) {
                    feedDecoder(length, nalType)
                }
            }
        }
    }

    private fun attemptConfiguration() {
        if (isConfigured || targetSurface == null) return
        val sps = spsBytes ?: return
        val pps = ppsBytes ?: return
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(pps))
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

    private fun feedDecoder(length: Int, nalType: Int) {
        val codec = mediaCodec ?: return
        try {
            // SPS(7), PPS(8), and IDR(5) are all critical for starting a stream/recording
            val isHeaderOrKeyframe = nalType == 7 || nalType == 8 || nalType == 5
            val flags = if (isHeaderOrKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0

            val index = codec.dequeueInputBuffer(10000)
            if (index >= 0) {
                val inputBuffer = codec.getInputBuffer(index)
                inputBuffer?.clear()
                inputBuffer?.put(buffer, 0, length)

                sampleInfo.set(0, length, System.nanoTime() / 1000, flags)

                // The recorder copies the sample synchronously, so wrapping the live buffer is safe
                onSampleDecoded?.invoke(ByteBuffer.wrap(buffer, 0, length), sampleInfo)
                codec.queueInputBuffer(index, 0, length, sampleInfo.presentationTimeUs, sampleInfo.flags)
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
                        _frameCount.update { it + 1 }
                    }
                } catch (e: Exception) { break }
            }
        }
    }

    fun release() {
        synchronized(lock) { releaseLocked() }
    }

    private fun releaseLocked() {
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
            scanIndex = 0
            spsBytes = null
            ppsBytes = null
            currentFormat = null
            _frameCount.value = 0
            videoRepository.updateStreamingState(false)
        }
    }
}

private const val ZERO: Byte = 0x00
private const val ONE: Byte = 0x01
