package com.decouvertes.decoviews.recording

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer

class MediaRecorder(private val context: Context) {

    private var muxer: MediaMuxer? = null
    private var videoTrackIndex = -1
    var isRecording = false
        private set

    private var startTimeUs = -1L
    private var lastPtsUs = 0L
    private var currentFile: File? = null
    private var samplesWritten = 0

    /**
     * Starts muxing the camera's H.264 stream into a temporary MP4 in the cache directory.
     * The file is published to the gallery (with watermark) by [VideoWatermarker] after [stopRecording].
     */
    fun startRecording(width: Int, height: Int) {
        if (isRecording) return
        try {
            val file = File(context.cacheDir, "DecoView_VID_${System.currentTimeMillis()}.mp4")
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            currentFile = file
            isRecording = true
            videoTrackIndex = -1
            startTimeUs = -1L
            lastPtsUs = 0L
            samplesWritten = 0
            Timber.i("Recording started: ${file.name}")
        } catch (e: Exception) {
            Timber.e(e, "Failed to start MediaMuxer")
        }
    }

    fun addVideoTrack(format: MediaFormat) {
        if (!isRecording || videoTrackIndex != -1) return
        try {
            videoTrackIndex = muxer!!.addTrack(format)
            muxer!!.start()
            Timber.i("MP4 Muxer Track Configured and Started.")
        } catch (e: Exception) {
            Timber.e(e, "Failed to configure MP4 track")
        }
    }

    fun writeSampleData(byteBuffer: ByteBuffer, bufferInfo: MediaCodec.BufferInfo) {
        if (!isRecording || videoTrackIndex == -1) return
        
        try {
            if (startTimeUs == -1L) {
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                    startTimeUs = bufferInfo.presentationTimeUs
                } else {
                    return
                }
            }

            var ptsUs = bufferInfo.presentationTimeUs - startTimeUs
            if (ptsUs <= lastPtsUs) {
                ptsUs = lastPtsUs + 1000 
            }
            lastPtsUs = ptsUs

            val relativeInfo = MediaCodec.BufferInfo()
            relativeInfo.set(bufferInfo.offset, bufferInfo.size, ptsUs, bufferInfo.flags)
            
            muxer!!.writeSampleData(videoTrackIndex, byteBuffer, relativeInfo)
            samplesWritten++
        } catch (e: Exception) {
            Timber.e("Error writing frame to MP4")
        }
    }

    /** Finalizes the recording. Returns the raw MP4, or null if nothing usable was recorded. */
    fun stopRecording(): File? {
        if (!isRecording) return null
        val file = currentFile
        var ok = false
        try {
            isRecording = false
            if (samplesWritten > 0) {
                muxer?.stop()
                ok = true
            }
            Timber.i("Recording stopped: ${file?.name}, $samplesWritten samples")
        } catch (e: Exception) {
            Timber.e(e, "Error stopping MediaMuxer. File may be incomplete.")
        } finally {
            try { muxer?.release() } catch (_: Exception) { }
            muxer = null
            videoTrackIndex = -1
            currentFile = null
        }
        if (!ok) file?.delete()
        return if (ok) file else null
    }
}
