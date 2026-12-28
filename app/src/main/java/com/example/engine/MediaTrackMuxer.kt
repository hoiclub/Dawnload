package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor as AndroidMediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object MediaTrackMuxer {

    /**
     * Losslessly remuxes a single container (e.g., concatenated MPEG-TS, fMP4, MKV, MOV, WebM)
     * into a standard playable .mp4 file using Android's native MediaExtractor + MediaMuxer
     * with ZERO re-encoding and strictly monotonic presentation timestamps.
     *
     * Returns true only when [outputFile] exists and contains valid muxed MP4 data (> 1 KB).
     */
    fun remuxToMp4(inputFile: File, outputFile: File): Boolean {
        if (!inputFile.exists() || inputFile.length() < 512L) return false

        val samePath = runCatching { inputFile.canonicalPath == outputFile.canonicalPath }.getOrDefault(false)
        val tempOut = if (samePath) {
            File(outputFile.parentFile, "${outputFile.name}.remux_tmp.mp4")
        } else {
            outputFile
        }
        runCatching { if (tempOut.exists()) tempOut.delete() }

        val extractor = AndroidMediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        val ok = try {
            extractor.setDataSource(inputFile.absolutePath)

            var videoSrcTrack = -1
            var videoFormat: MediaFormat? = null
            var audioSrcTrack = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    videoSrcTrack == -1 && mime.startsWith("video/", ignoreCase = true) -> {
                        videoSrcTrack = i
                        videoFormat = fmt
                    }
                    audioSrcTrack == -1 && mime.startsWith("audio/", ignoreCase = true) -> {
                        audioSrcTrack = i
                        audioFormat = fmt
                    }
                }
            }

            if (videoSrcTrack == -1 && audioSrcTrack == -1) return false

            tempOut.parentFile?.mkdirs()
            muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val trackMap = HashMap<Int, Int>()
            if (videoSrcTrack != -1 && videoFormat != null) {
                val outVideo = runCatching { muxer.addTrack(videoFormat) }.getOrDefault(-1)
                if (outVideo != -1) {
                    extractor.selectTrack(videoSrcTrack)
                    trackMap[videoSrcTrack] = outVideo
                }
            }
            if (audioSrcTrack != -1 && audioFormat != null) {
                val outAudio = runCatching { muxer.addTrack(audioFormat) }.getOrDefault(-1)
                if (outAudio != -1) {
                    extractor.selectTrack(audioSrcTrack)
                    trackMap[audioSrcTrack] = outAudio
                }
            }

            if (trackMap.isEmpty()) return false

            // Preserve orientation metadata when present
            if (videoFormat != null && videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching { muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION)) }
            }

            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(estimateBufferSize(videoFormat, audioFormat))
            val info = MediaCodec.BufferInfo()
            val lastPtsByTrack = HashMap<Int, Long>()
            var writtenSamples = 0L

            while (true) {
                val srcTrack = extractor.sampleTrackIndex
                if (srcTrack < 0) break
                val dstTrack = trackMap[srcTrack]
                if (dstTrack == null) {
                    extractor.advance()
                    continue
                }
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                if (sampleSize > 0) {
                    val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                    val prevPts = lastPtsByTrack[dstTrack]
                    val safePts = if (prevPts != null && rawPts <= prevPts) prevPts + 1L else rawPts
                    lastPtsByTrack[dstTrack] = safePts

                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = safePts
                    val flags = extractor.sampleFlags
                    info.flags = if ((flags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(dstTrack, buffer, info)
                    writtenSamples++
                }
                extractor.advance()
            }

            writtenSamples > 0L
        } catch (_: Throwable) {
            false
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }

        if (!ok || !tempOut.exists() || tempOut.length() < 1024L) {
            if (samePath) runCatching { tempOut.delete() }
            return false
        }

        if (samePath) {
            val replaced = runCatching {
                tempOut.copyTo(outputFile, overwrite = true)
                tempOut.delete()
                outputFile.exists() && outputFile.length() > 1024L
            }.getOrDefault(false)
            return replaced
        }
        return true
    }

    /**
     * Convenience wrapper that losslessly muxes separate video and audio files strictly into MP4.
     */
    fun muxVideoAndAudioToMp4(
        videoFile: File,
        audioFile: File,
        outputFile: File
    ): Boolean = muxVideoAndAudio(videoFile, audioFile, outputFile, isWebm = false)

    /**
     * Losslessly muxes separate video-only and audio-only streams (e.g., HLS/DASH video + audio)
     * into a single playable container using Android's native MediaExtractor + MediaMuxer
     * with strictly monotonic PTS clamping.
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

        val ok = try {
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
            runCatching { if (outputFile.exists()) outputFile.delete() }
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

            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching { muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION)) }
            }

            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(estimateBufferSize(videoFormat, audioFormat))
            val info = MediaCodec.BufferInfo()

            var lastVideoPts: Long? = null
            var videoSamples = 0L
            while (true) {
                buffer.clear()
                val sampleSize = videoExtractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                if (sampleSize > 0) {
                    val rawPts = videoExtractor.sampleTime.coerceAtLeast(0L)
                    val safePts = if (lastVideoPts != null && rawPts <= lastVideoPts) lastVideoPts + 1L else rawPts
                    lastVideoPts = safePts
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = safePts
                    val flags = videoExtractor.sampleFlags
                    info.flags = if ((flags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(outVideoTrack, buffer, info)
                    videoSamples++
                }
                videoExtractor.advance()
            }

            if (outAudioTrack != -1) {
                var lastAudioPts: Long? = null
                while (true) {
                    buffer.clear()
                    val sampleSize = audioExtractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    if (sampleSize > 0) {
                        val rawPts = audioExtractor.sampleTime.coerceAtLeast(0L)
                        val safePts = if (lastAudioPts != null && rawPts <= lastAudioPts) lastAudioPts + 1L else rawPts
                        lastAudioPts = safePts
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = safePts
                        val flags = audioExtractor.sampleFlags
                        info.flags = if ((flags and AndroidMediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        muxer.writeSampleData(outAudioTrack, buffer, info)
                    }
                    audioExtractor.advance()
                }
            }

            videoSamples > 0L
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

        return ok && outputFile.exists() && outputFile.length() > 1024L
    }

    private fun estimateBufferSize(videoFormat: MediaFormat?, audioFormat: MediaFormat?): Int {
        val vMax = videoFormat?.let {
            if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        } ?: 0
        val aMax = audioFormat?.let {
            if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        } ?: 0
        return maxOf(1024 * 1024, vMax, aMax).coerceAtMost(8 * 1024 * 1024)
    }
}
