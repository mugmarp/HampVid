package com.hamp.vid.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object PlatformVideoAudioMuxer {

    private const val MAX_SAMPLE_BUFFER_BYTES = 16 * 1024 * 1024
    private const val DEFAULT_SAMPLE_BUFFER_BYTES = 2 * 1024 * 1024

    fun muxVideoAndAudio(
        videoFile: File,
        audioFile: File,
        output: File,
        active: () -> Boolean = { true }
    ): Map<String, Any> {
        require(
            videoFile != output &&
                audioFile != output &&
                videoFile.isFile &&
                audioFile.isFile &&
                !output.exists()
        ) {
            "Invalid video/audio muxing files."
        }

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.path)
            val compatibleVideoMimes = setOf("video/avc", "video/hevc", "video/mp4v-es")
            val videoIndex = (0 until videoExtractor.trackCount).firstOrNull { idx ->
                videoExtractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME) == "video/avc"
            } ?: (0 until videoExtractor.trackCount).firstOrNull { idx ->
                videoExtractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME) in compatibleVideoMimes
            } ?: error("Downloaded video stream has no MP4-muxable video track (H.264/HEVC).")
            val videoFormat = videoExtractor.getTrackFormat(videoIndex)
            videoExtractor.selectTrack(videoIndex)

            audioExtractor.setDataSource(audioFile.path)
            val audioIndex = (0 until audioExtractor.trackCount).firstOrNull { idx ->
                audioExtractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            } ?: error("Downloaded audio stream contains no compatible AAC audio track for MP4 muxing.")
            val audioFormat = audioExtractor.getTrackFormat(audioIndex)
            audioExtractor.selectTrack(audioIndex)

            val writer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                writer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
            val muxVideoTrack = writer.addTrack(videoFormat)
            val muxAudioTrack = writer.addTrack(audioFormat)
            writer.start()

            val videoMaxInput = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                DEFAULT_SAMPLE_BUFFER_BYTES
            }
            val audioMaxInput = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                1024 * 1024
            }
            val requestedBuffer = maxOf(videoMaxInput, audioMaxInput, DEFAULT_SAMPLE_BUFFER_BYTES)
            require(requestedBuffer <= MAX_SAMPLE_BUFFER_BYTES) {
                "Media sample buffer exceeds the muxing limit."
            }

            val buffer = ByteBuffer.allocateDirect(requestedBuffer)
            val info = MediaCodec.BufferInfo()

            var videoFirstTs = -1L
            var audioFirstTs = -1L
            var videoSamples = 0L
            var audioSamples = 0L
            var videoDone = false
            var audioDone = false

            while (!videoDone || !audioDone) {
                if (!active() || Thread.currentThread().isInterrupted) {
                    throw TransferStopped()
                }

                val rawVideoTs = if (!videoDone) videoExtractor.sampleTime else -1L
                val rawAudioTs = if (!audioDone) audioExtractor.sampleTime else -1L
                if (rawVideoTs < 0L) videoDone = true
                if (rawAudioTs < 0L) audioDone = true
                if (videoDone && audioDone) break

                val normVideoTs = if (!videoDone) {
                    if (videoFirstTs < 0L) 0L else (rawVideoTs - videoFirstTs).coerceAtLeast(0L)
                } else {
                    Long.MAX_VALUE
                }
                val normAudioTs = if (!audioDone) {
                    if (audioFirstTs < 0L) 0L else (rawAudioTs - audioFirstTs).coerceAtLeast(0L)
                } else {
                    Long.MAX_VALUE
                }

                val writeVideo = !videoDone && (audioDone || normVideoTs <= normAudioTs)
                val extractor = if (writeVideo) videoExtractor else audioExtractor
                val targetTrack = if (writeVideo) muxVideoTrack else muxAudioTrack

                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    if (writeVideo) videoDone = true else audioDone = true
                    continue
                }
                require(size <= buffer.capacity()) { "Media sample exceeds the muxing buffer." }
                require((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) == 0) {
                    "Encrypted media is unsupported."
                }

                val sampleTs = extractor.sampleTime
                require(sampleTs >= 0L) { "Invalid media sample timestamp." }
                val ptsUs = if (writeVideo) {
                    if (videoFirstTs < 0L) videoFirstTs = sampleTs
                    videoSamples++
                    (sampleTs - videoFirstTs).coerceAtLeast(0L)
                } else {
                    if (audioFirstTs < 0L) audioFirstTs = sampleTs
                    audioSamples++
                    (sampleTs - audioFirstTs).coerceAtLeast(0L)
                }

                var flags = 0
                val sampleFlags = extractor.sampleFlags
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                    flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                }

                info.set(0, size, ptsUs, flags)
                writer.writeSampleData(targetTrack, buffer, info)
                val advanced = extractor.advance()
                if (!advanced) {
                    if (writeVideo) videoDone = true else audioDone = true
                }
            }

            require(videoSamples > 0 && audioSamples > 0) {
                "Downloaded video or audio track is empty."
            }
            writer.stop()
            writer.release()
            muxer = null

            MediaValidation.check(output, audioOnly = false, expectedMime = "video/mp4")
            return mapOf("sizeBytes" to output.length(), "mimeType" to "video/mp4")
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally {
            try {
                muxer?.let { runCatching { it.release() } }
            } finally {
                runCatching { videoExtractor.release() }
                runCatching { audioExtractor.release() }
            }
        }
    }
}
