package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor as AndroidMediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object MediaTrackMuxer {

    /**
     * Losslessly muxes separate video-only and audio-only streams (e.g., YouTube 1080p/720p MP4 + M4A)
     * into a single playable container using Android's native MediaExtractor + MediaMuxer.
     */
    fun muxVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        isWebm: Boolean = false
    ): Boolean {
        if (!videoFile.exists() || videoFile.length() < 512L) return false
        if (!audioFile.exists() || audioFile.length() < 256L) return false

        val videoExtractor = AndroidMediaExtractor()
        val audioExtractor = AndroidMediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        return try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrackIdx = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/", ignoreCase = true)) {
                    videoTrackIdx = i
                    videoFormat = fmt
                    break
                }
            }

            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }

            if (videoTrackIdx == -1 || videoFormat == null) return false

            videoExtractor.selectTrack(videoTrackIdx)
            if (audioTrackIdx != -1 && audioFormat != null) {
                audioExtractor.selectTrack(audioTrackIdx)
            }

            outputFile.parentFile?.mkdirs()
            val containerFormat = if (isWebm) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            muxer = MediaMuxer(outputFile.absolutePath, containerFormat)

            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = if (audioTrackIdx != -1 && audioFormat != null) {
                runCatching { muxer.addTrack(audioFormat) }.getOrDefault(-1)
            } else {
                -1
            }

            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()

            // Copy all video samples
            while (true) {
                buffer.clear()
                val sampleSize = videoExtractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = videoExtractor.sampleTime.coerceAtLeast(0L)
                val flags = videoExtractor.sampleFlags
                info.flags = if ((flags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(outVideoTrack, buffer, info)
                videoExtractor.advance()
            }

            // Copy all audio samples
            if (outAudioTrack != -1) {
                while (true) {
                    buffer.clear()
                    val sampleSize = audioExtractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = audioExtractor.sampleTime.coerceAtLeast(0L)
                    val flags = audioExtractor.sampleFlags
                    info.flags = if ((flags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(outAudioTrack, buffer, info)
                    audioExtractor.advance()
                }
            }

            outputFile.exists() && outputFile.length() > 1024L
        } catch (_: Throwable) {
            false
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }
}
