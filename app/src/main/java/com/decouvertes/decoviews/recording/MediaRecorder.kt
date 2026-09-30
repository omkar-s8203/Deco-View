package com.decouvertes.decoviews.recording

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import timber.log.Timber
import java.nio.ByteBuffer

class MediaRecorder(private val context: Context) {

    private var muxer: MediaMuxer? = null
    private var videoTrackIndex = -1
    var isRecording = false
        private set

    private var startTimeUs = -1L
    private var lastPtsUs = 0L
    private var currentVideoUri: Uri? = null

    fun startRecording(width: Int, height: Int) {
        if (isRecording) return
        try {
            val filename = "DecoView_VID_${System.currentTimeMillis()}.mp4"
            
            val contentValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, filename)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                // FIX: Android MediaStore does NOT allow 'Download' for Video. Must use 'Movies' or 'DCIM'.
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/DecoView")
            }

            val resolver = context.contentResolver
            currentVideoUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)

            currentVideoUri?.let { uri ->
                val pfd = resolver.openFileDescriptor(uri, "rw")
                if (pfd != null) {
                    muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    isRecording = true
                    videoTrackIndex = -1
                    startTimeUs = -1L
                    lastPtsUs = 0L
                    Timber.i("Recording started: Movies/DecoView/$filename")
                } else {
                    Timber.e("Failed to open file descriptor for video.")
                }
            } ?: run {
                Timber.e("Failed to insert MediaStore entry for video.")
            }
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
        } catch (e: Exception) {
            Timber.e("Error writing frame to MP4")
        }
    }

    fun stopRecording() {
        if (!isRecording) return
        try {
            isRecording = false
            muxer?.stop()
            muxer?.release()
            Timber.i("Recording stopped successfully and finalized in Movies/DecoView/")
        } catch (e: Exception) {
            Timber.e(e, "Error stopping MediaMuxer. File may be incomplete.")
        } finally {
            muxer = null
            videoTrackIndex = -1
            currentVideoUri = null
        }
    }
}
