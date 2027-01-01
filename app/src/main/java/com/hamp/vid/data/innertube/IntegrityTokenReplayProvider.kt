package com.hamp.vid.data.innertube

import android.content.Context
import android.util.Base64
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Opt-in integrity-token replay provider, clean-room re-implementation of the
 * SnapTube 7.70.1 `o/C7310sb` flow (asset: assets/youtube/getpo_precoded).
 *
 * Attributed experimental module: disabled by default via
 * SharedPreferences("hampvid_extractor_resilience").getBoolean("integrity_token_replay_enabled", false).
 * Live probe of the bundled asset on 2027-01-01 returned HTTP 200 with 0 bytes
 * (empty protobuf), so this path is not expected to mint tokens until Google accepts
 * the descriptor again; it is kept as an opt-in, testable recovery surface.
 */
class IntegrityTokenReplayProvider(
    context: Context,
    private val httpClient: OkHttpClient,
) : PoTokenProvider {

    private val prefs = context.getSharedPreferences("hampvid_extractor_resilience", Context.MODE_PRIVATE)
    private val assetBytes: ByteArray? = runCatching {
        context.assets.open("youtube/getpo_precoded").use { it.readBytes() }
    }.getOrNull()

    @Volatile private var lastError: String? = null
    private val lock = Any()
    private var cachedVisitor: String? = null
    private var cachedToken: String? = null
    private var cachedUntilMs: Long = 0L

    override fun lastErrorMessage(): String? = lastError

    override fun invalidateSession() {
        synchronized(lock) {
            cachedVisitor = null
            cachedToken = null
            cachedUntilMs = 0L
        }
    }

    override suspend fun getTokens(
        visitorData: String?,
        videoId: String?,
        apiKey: String?,
        region: String
    ): PoTokenBundle? {
        if (!prefs.getBoolean(KEY_ENABLED, false)) {
            lastError = "integrity replay disabled"
            return null
        }
        if (visitorData.isNullOrBlank()) {
            lastError = "visitorData is empty"
            return null
        }
        val payload = assetBytes
        if (payload == null || payload.isEmpty()) {
            lastError = "pot_asset_missing"
            return null
        }
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (visitorData == cachedVisitor && now < cachedUntilMs && cachedToken != null) {
                lastError = null
                return PoTokenBundle(
                    playerPoToken = cachedToken,
                    streamingPoToken = null,
                    visitorData = visitorData,
                    source = "integrity_replay"
                )
            }
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(ENDPOINT)
                    .header("User-Agent", "GmsCore/250832016")
                    .post(payload.toRequestBody(PROTOBUF_MEDIA_TYPE))
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.bytes() ?: ByteArray(0)
                    if (!response.isSuccessful || body.isEmpty()) {
                        lastError = "invalid_response (HTTP ${response.code}, ${body.size} bytes)"
                        return@withContext null
                    }
                    val parsed = decodePotResponse(body)
                    val desc = parsed.desc
                    if (desc == null || desc.isEmpty()) {
                        lastError = "invalid_response (missing desc)"
                        return@withContext null
                    }
                    val encrypted = buildEncryptedDescriptor(visitorData, desc)
                    val sid = buildServiceIntegrityDimensions(encrypted, parsed.backup)
                    val token = Base64.encodeToString(
                        sid, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                    )
                    val ttlSec = (parsed.timeSeconds ?: 7200).toLong() - 1800L
                    synchronized(lock) {
                        cachedVisitor = visitorData
                        cachedToken = token
                        cachedUntilMs = System.currentTimeMillis() + maxOf(5 * 60_000L, ttlSec * 1000L)
                    }
                    lastError = null
                    PoTokenBundle(
                        playerPoToken = token,
                        streamingPoToken = null,
                        visitorData = visitorData,
                        source = "integrity_replay"
                    )
                }
            }.getOrElse {
                lastError = it.javaClass.simpleName + ": " + it.message.orEmpty()
                null
            }
        }
    }

    private data class PotResponse(val desc: ByteArray?, val timeSeconds: Int?, val backup: ByteArray?)

    private fun decodePotResponse(raw: ByteArray): PotResponse {
        var i = 0
        var desc: ByteArray? = null
        var time: Int? = null
        var backup: ByteArray? = null
        fun varint(): Long {
            var v = 0L; var shift = 0
            while (i < raw.size) {
                val b = raw[i++].toInt()
                v = v or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return v
                shift += 7
            }
            error("truncated varint")
        }
        while (i < raw.size) {
            val tag = varint().toInt()
            when (tag ushr 3) {
                1 -> { val n = varint().toInt(); require(i + n <= raw.size); desc = raw.copyOfRange(i, i + n); i += n }
                2 -> time = varint().toInt()
                3 -> { val n = varint().toInt(); require(i + n <= raw.size); backup = raw.copyOfRange(i, i + n); i += n }
                else -> error("unknown PotResponse field ${tag ushr 3}")
            }
        }
        return PotResponse(desc, time, backup)
    }

    private fun buildEncryptedDescriptor(visitorData: String, desc: ByteArray): ByteArray {
        val descriptor = ByteArrayOutputStream()
        writeVarint(descriptor, (1 shl 3).or(0)) // time = 26
        writeVarint(descriptor, 26L)
        writeBytesField(descriptor, 2, visitorData.toByteArray(Charsets.UTF_8))
        writeBytesField(descriptor, 3, PACKAGE_NAME.toByteArray(Charsets.UTF_8))
        writeBytesField(descriptor, 4, PACKAGE_SIGNATURE)
        writeBytesField(descriptor, 5, desc)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(AES_KEY, "AES"), GCMParameterSpec(128, IV))
        val encrypted = cipher.doFinal(descriptor.toByteArray())
        return ByteArrayOutputStream().apply {
            write(PREFIX)
            write(IV)
            write(encrypted)
        }.toByteArray()
    }

    private fun buildServiceIntegrityDimensions(encrypted: ByteArray, backup: ByteArray?): ByteArray {
        val content = ByteArrayOutputStream().apply {
            writeBytesField(this, 1, encrypted)
            if (backup != null && backup.isNotEmpty()) writeBytesField(this, 2, backup)
        }.toByteArray()
        val container = ByteArrayOutputStream().apply { writeBytesField(this, 1, content) }.toByteArray()
        return ByteArrayOutputStream().apply { writeBytesField(this, 1, container) }.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v >= 0x80) {
            out.write((v.toInt() and 0x7f) or 0x80)
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    private fun writeBytesField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        writeVarint(out, (field shl 3).or(2).toLong())
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private companion object {
        const val ENDPOINT =
            "https://deviceintegritytokens-pa.googleapis.com/v1/getPoIntegrityToken?alt=proto&key=AIzaSyBtL0AK6Hzgr69rQyeyhi-V1lmtsPGZd1M"
        val PROTOBUF_MEDIA_TYPE = "application/x-protobuf".toMediaType()
        const val KEY_ENABLED = "integrity_token_replay_enabled"
        const val PACKAGE_NAME = "com.google.android.youtube"

        // Constants verified from SnapTube 7.70.1 o/C7310sb.java (attributed lab module).
        val AES_KEY = byteArrayOf(
            -70, 52, 66, -9, -15, 24, 52, -14, -104, -109, -13, -46, 95, -118, 64, -41
        )
        val PREFIX = byteArrayOf(1, 14, 1, 110, -35)
        val IV = byteArrayOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1)
        val PACKAGE_SIGNATURE = byteArrayOf(
            61, 122, 18, 35, 1, -102, -93, -99, -98, -96, -29, 67, 106, -73, -64, -119,
            107, -5, 79, -74, 121, -12, -34, 95, -25, -62, 63, 50, 108, -113, -103, 74
        )
    }
}
