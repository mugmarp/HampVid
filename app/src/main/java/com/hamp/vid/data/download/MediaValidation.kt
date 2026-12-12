package com.hamp.vid.data.download

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer

internal object MediaValidation {
    fun matchesContainer(bytes: ByteArray, mime: String?): Boolean {
        fun text(start: Int, count: Int) =
            if (bytes.size >= start + count) String(bytes, start, count, Charsets.US_ASCII) else ""
        return when (mime?.substringBefore(';')) {
            "audio/mp4", "video/mp4" -> text(4, 4) == "ftyp"
            "audio/webm", "video/webm" -> bytes.size >= 4 &&
                bytes.take(4).map { it.toInt() and 255 } == listOf(0x1a, 0x45, 0xdf, 0xa3) &&
                String(bytes, Charsets.ISO_8859_1).contains("webm")
            "audio/ogg" -> text(0, 4) == "OggS"
            "audio/mpeg" -> text(0, 3) == "ID3" ||
                (bytes.size >= 2 && (bytes[0].toInt() and 255) == 255 && (bytes[1].toInt() and 0xe0) == 0xe0)
            null, "" -> true
            else -> false
        }
    }

    fun check(file: File, audioOnly: Boolean, expectedMime: String? = null) {
        require(file.isFile && file.length() > 0) { "The media file is empty." }
        val prefix = ByteArray(minOf(file.length(), 4096).toInt())
        file.inputStream().use { stream ->
            var offset = 0
            while (offset < prefix.size) {
                val count = stream.read(prefix, offset, prefix.size - offset)
                if (count < 0) break
                offset += count
            }
        }
        require(matchesContainer(prefix, expectedMime)) { "The file container does not match the selected output." }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            var audio = false
            var video = false
            var reusableBuffer: ByteBuffer? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/") && !mime.startsWith("video/")) continue
                val baseExpected = expectedMime?.substringBefore(';')?.trim()?.lowercase()
                val requiresExplicitDuration = baseExpected == null || baseExpected in setOf("audio/mp4", "video/mp4")
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    require(format.getLong(MediaFormat.KEY_DURATION) > 0) {
                        "Media duration is invalid."
                    }
                } else {
                    require(!requiresExplicitDuration) { "Media duration is missing." }
                }
                extractor.selectTrack(index)
                val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                } else {
                    1024 * 1024
                }
                require(size in 1..16 * 1024 * 1024) { "Media sample exceeds the validation buffer." }
                val targetCap = maxOf(size, 256 * 1024)
                val buf = if (reusableBuffer == null || reusableBuffer.capacity() < targetCap) {
                    ByteBuffer.allocate(targetCap).also { reusableBuffer = it }
                } else {
                    reusableBuffer.clear()
                    reusableBuffer
                }
                require(extractor.readSampleData(buf, 0) > 0) {
                    "Media track contains no samples."
                }
                extractor.unselectTrack(index)
                audio = audio || mime.startsWith("audio/")
                video = video || mime.startsWith("video/")
            }
            require(audio && (audioOnly || video)) { "Required audio/video tracks are missing." }
        } finally {
            extractor.release()
        }
    }
}
