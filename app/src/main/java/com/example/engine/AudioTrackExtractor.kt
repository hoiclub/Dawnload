package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor as AndroidMediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

data class ExtractedAudioResult(
    val success: Boolean,
    val mimeType: String,
    val extension: String
)

object AudioTrackExtractor {

    /**
     * Losslessly extracts the audio track from a downloaded video container (MP4, TS, WebM, MKV)
     * into an audio-only file using Android's native MediaExtractor + MediaMuxer.
     */
    fun extractAudio(inputVideoFile: File, outputAudioFile: File): ExtractedAudioResult {
        if (!inputVideoFile.exists() || inputVideoFile.length() == 0L) {
            return ExtractedAudioResult(false, "audio/mp4", "m4a")
        }

        val extractor = AndroidMediaExtractor()
        try {
            extractor.setDataSource(inputVideoFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) {
                return ExtractedAudioResult(false, "audio/mp4", "m4a")
            }

            extractor.selectTrack(audioTrackIndex)
            val audioMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
            val maxInputSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(256 * 1024)
            } else {
                512 * 1024
            }

            // Raw MP3 frames can be written directly as .mp3 without MP4 muxing
            if (audioMime == "audio/mpeg") {
                val buffer = ByteBuffer.allocate(maxInputSize)
                val chunk = ByteArray(maxInputSize)
                outputAudioFile.parentFile?.mkdirs()
                FileOutputStream(outputAudioFile).use { out ->
                    while (true) {
                        buffer.clear()
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break
                        buffer.rewind()
                        buffer.get(chunk, 0, sampleSize)
                        out.write(chunk, 0, sampleSize)
                        extractor.advance()
                    }
                }
                val ok = outputAudioFile.exists() && outputAudioFile.length() > 0L
                return ExtractedAudioResult(ok, "audio/mpeg", "mp3")
            }

            val isWebmAudio = audioMime.contains("opus") || audioMime.contains("vorbis")
            val muxerFormat = if (isWebmAudio) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            val outMime = if (isWebmAudio) "audio/webm" else "audio/mp4"
            val outExt = if (isWebmAudio) "webm" else "m4a"

            outputAudioFile.parentFile?.mkdirs()
            val muxer = MediaMuxer(outputAudioFile.absolutePath, muxerFormat)
            var muxerStarted = false
            try {
                val muxerTrackIndex = muxer.addTrack(audioFormat)
                muxer.start()
                muxerStarted = true

                val buffer = ByteBuffer.allocate(maxInputSize)
                val bufferInfo = MediaCodec.BufferInfo()
                while (true) {
                    buffer.clear()
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    val sampleFlags = extractor.sampleFlags
                    bufferInfo.flags = if ((sampleFlags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
                    extractor.advance()
                }
            } finally {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }

            val ok = outputAudioFile.exists() && outputAudioFile.length() > 0L
            return ExtractedAudioResult(ok, outMime, outExt)
        } catch (_: Throwable) {
            return ExtractedAudioResult(false, "audio/mp4", "m4a")
        } finally {
            runCatching { extractor.release() }
        }
    }
}
